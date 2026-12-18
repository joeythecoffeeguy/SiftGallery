package com.inferno.gallery.sift

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.util.Size
import com.inferno.gallery.data.BucketNames
import com.inferno.gallery.data.ai.SmartSearchEngine
import com.inferno.gallery.data.db.CoreMediaEntity
import com.inferno.gallery.data.db.DatabaseProvider
import com.inferno.gallery.workers.utils.AiWorkerCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One flagged photo or video, ready to show. */
data class SiftItem(
    val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val size: Long,
    val scores: SiftClassifier.Scores
)

data class SiftResults(
    val explicit: List<SiftItem> = emptyList(),
    val suggestive: List<SiftItem> = emptyList(),
    val scannedCount: Int = 0
)

data class SiftFolder(val count: Int = 0, val bytes: Long = 0L)

/**
 * Looks at every photo and video once and remembers what it found.
 *
 * Photos that Smart Search has already indexed cost nothing: their stored vector is reused.
 * Other photos and all videos are read and run through the model here.
 * It only labels. It never moves or deletes anything by itself.
 */
object SiftScanner {
    private const val TAG = "SiftScanner"

    /** Album names used when the person sorts the flagged items into folders. */
    const val FOLDER_EXPLICIT = "Sift Explicit"
    const val FOLDER_SUGGESTIVE = "Sift Suggestive"

    enum class Problem { NONE, NOT_SUPPORTED, MODEL_MISSING, FAILED }

    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val problem: Problem = Problem.NONE,
        /** Goes up every time saved results change, so screens know to read them again. */
        val revision: Int = 0
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var job: Job? = null

    fun folderFor(label: SiftLabel): String? = when (label) {
        SiftLabel.EXPLICIT -> FOLDER_EXPLICIT
        SiftLabel.SUGGESTIVE -> FOLDER_SUGGESTIVE
        SiftLabel.FINE -> null
    }

    fun isSiftFolder(bucket: String?): Boolean =
        bucket == FOLDER_EXPLICIT || bucket == FOLDER_SUGGESTIVE

    fun bumpRevision() {
        _state.value = _state.value.let { it.copy(revision = it.revision + 1) }
    }

    @Synchronized
    fun start(context: Context, rescanEverything: Boolean = false) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            try {
                run(app, rescanEverything)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Scan failed", t)
                _state.value = _state.value.copy(problem = Problem.FAILED)
            } finally {
                _state.value = _state.value.let {
                    it.copy(running = false, revision = it.revision + 1)
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(context: Context, rescanEverything: Boolean) {
        if (!SmartSearchEngine.isSupported()) {
            _state.value = _state.value.copy(problem = Problem.NOT_SUPPORTED)
            return
        }
        val engine = SmartSearchEngine.getInstance(context)
        if (!engine.isModelDownloaded()) {
            _state.value = _state.value.copy(problem = Problem.MODEL_MISSING)
            return
        }
        _state.value = _state.value.copy(running = true, done = 0, total = 0, problem = Problem.NONE)

        val db = DatabaseProvider.getDatabase(context)
        val store = SiftStore.get(context)
        if (rescanEverything) store.clear()

        val media = withContext(Dispatchers.IO) {
            db.mediaDao().getAllMedia().filter { it.bucketName != BucketNames.TRASH }
        }
        val known = withContext(Dispatchers.IO) { store.all().associateBy { it.mediaId } }
        val liveIds = media.mapTo(HashSet()) { it.id }
        withContext(Dispatchers.IO) { store.delete(known.keys.filter { it !in liveIds }) }

        val todo = media.filter { m ->
            val k = known[m.id]
            k == null || k.dateModified != m.dateModified || k.size != m.size
        }
        _state.value = _state.value.copy(total = todo.size)
        if (todo.isEmpty()) return

        val bank = withContext(Dispatchers.Default) {
            SiftClassifier.PromptBank(
                explicit = SiftClassifier.EXPLICIT_PROMPTS.map { engine.encodeText(it) },
                suggestive = SiftClassifier.SUGGESTIVE_PROMPTS.map { engine.encodeText(it) },
                fine = SiftClassifier.FINE_PROMPTS.map { engine.encodeText(it) }
            )
        }

        var leased = false
        val pending = ArrayList<SiftStore.Row>(64)
        try {
            for ((index, m) in todo.withIndex()) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val scores: SiftClassifier.Scores? = try {
                    if (!m.isVideo) {
                        val stored = withContext(Dispatchers.IO) { db.embeddingDao().getEmbedding(m.id)?.embedding }
                        val vector = stored ?: run {
                            if (!leased) { engine.acquireVisionModel(); leased = true }
                            encode(context, engine, loadImage(context, m))
                        }
                        vector?.let { SiftClassifier.score(it, bank) }
                    } else {
                        if (!leased) { engine.acquireVisionModel(); leased = true }
                        videoScores(context, engine, m, bank)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not read ${m.name}: ${t.message}")
                    null
                }
                // An unreadable file is saved as "fine" so it is not tried again on every scan.
                val s = scores ?: SiftClassifier.Scores(0f, 0f)
                pending += SiftStore.Row(m.id, s.explicit, s.suggestive, m.dateModified, m.size, false)
                if (pending.size >= 40) {
                    val batch = ArrayList(pending)
                    pending.clear()
                    withContext(Dispatchers.IO) { store.upsert(batch) }
                    _state.value = _state.value.let { it.copy(done = index + 1, revision = it.revision + 1) }
                } else if (index % 5 == 0) {
                    _state.value = _state.value.copy(done = index + 1)
                }
            }
        } finally {
            withContext(NonCancellable) {
                if (pending.isNotEmpty()) withContext(Dispatchers.IO) { store.upsert(pending) }
                if (leased) runCatching { engine.releaseVisionModel() }
            }
        }
        _state.value = _state.value.copy(done = todo.size)
    }

    private suspend fun encode(context: Context, engine: SmartSearchEngine, bitmap: Bitmap?): FloatArray? {
        if (bitmap == null) return null
        return try {
            // Same lock the gallery's own AI jobs use, so only one model runs at a time.
            AiWorkerCoordinator.withInferenceLock { engine.encodeImage(bitmap) }
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private suspend fun loadImage(context: Context, m: CoreMediaEntity): Bitmap? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(m.uriString)
        if (uri.scheme == "content") {
            runCatching { context.contentResolver.loadThumbnail(uri, Size(512, 512), null) }.getOrNull()
                ?.let { return@withContext it }
        }
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(m.filePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 256 && bounds.outHeight / (sample * 2) >= 256) sample *= 2
            BitmapFactory.decodeFile(m.filePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private suspend fun videoScores(
        context: Context,
        engine: SmartSearchEngine,
        m: CoreMediaEntity,
        bank: SiftClassifier.PromptBank
    ): SiftClassifier.Scores? {
        val uri = Uri.parse(m.uriString)
        val frames = ArrayList<SiftClassifier.Scores>()
        val retriever = MediaMetadataRetriever()
        try {
            val opened = withContext(Dispatchers.IO) {
                runCatching {
                    if (uri.scheme == "content") retriever.setDataSource(context, uri)
                    else retriever.setDataSource(m.filePath)
                }.isSuccess
            }
            if (opened) {
                val duration = m.durationMs?.takeIf { it > 0 }
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?: 0L
                for (p in SiftClassifier.framePositions(duration)) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val frame = withContext(Dispatchers.IO) {
                        runCatching {
                            retriever.getScaledFrameAtTime(
                                (duration * p * 1000).toLong(),
                                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                384,
                                384
                            )
                        }.getOrNull()
                    }
                    encode(context, engine, frame)?.let { frames += SiftClassifier.score(it, bank) }
                }
            }
        } finally {
            withContext(Dispatchers.IO) { runCatching { retriever.release() } }
        }
        if (frames.isEmpty()) {
            // Last try: the still picture Android keeps for the video.
            val thumb = withContext(Dispatchers.IO) {
                if (uri.scheme == "content") {
                    runCatching { context.contentResolver.loadThumbnail(uri, Size(512, 512), null) }.getOrNull()
                } else null
            }
            encode(context, engine, thumb)?.let { frames += SiftClassifier.score(it, bank) }
        }
        return if (frames.isEmpty()) null else SiftClassifier.combineFrames(frames)
    }

    /** Flagged items that are still where they were (not yet sorted, not in the trash). */
    suspend fun results(context: Context, sensitivity: SiftSensitivity): SiftResults = withContext(Dispatchers.IO) {
        val rows = SiftStore.get(context).all()
        val flagged = rows.filter { !it.cleared }
            .map { it to SiftClassifier.label(SiftClassifier.Scores(it.explicit, it.suggestive), sensitivity) }
            .filter { it.second != SiftLabel.FINE }
        if (flagged.isEmpty()) return@withContext SiftResults(scannedCount = rows.size)
        val media = DatabaseProvider.getDatabase(context).mediaDao()
            .getMediaByIdsListChunked(flagged.map { it.first.mediaId })
            .associateBy { it.id }
        val explicit = ArrayList<SiftItem>()
        val suggestive = ArrayList<SiftItem>()
        for ((row, label) in flagged) {
            val m = media[row.mediaId] ?: continue
            if (m.bucketName == BucketNames.TRASH || isSiftFolder(m.bucketName)) continue
            val item = SiftItem(
                m.id, Uri.parse(m.uriString), m.isVideo, m.size,
                SiftClassifier.Scores(row.explicit, row.suggestive)
            )
            if (label == SiftLabel.EXPLICIT) explicit += item else suggestive += item
        }
        explicit.sortByDescending { it.scores.explicit }
        suggestive.sortByDescending { it.scores.flagged }
        SiftResults(explicit, suggestive, rows.size)
    }

    suspend fun folder(context: Context, bucket: String): SiftFolder = withContext(Dispatchers.IO) {
        val items = DatabaseProvider.getDatabase(context).mediaDao().getMediaByBucket(bucket)
        SiftFolder(items.size, items.sumOf { it.size })
    }

    suspend fun markFine(context: Context, ids: Collection<Long>) = withContext(Dispatchers.IO) {
        SiftStore.get(context).setCleared(ids, true)
        bumpRevision()
    }
}
