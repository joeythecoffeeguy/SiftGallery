package com.inferno.gallery.sift

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.util.Size
import com.inferno.gallery.data.BucketNames
import com.inferno.gallery.data.db.CoreMediaEntity
import com.inferno.gallery.data.db.DatabaseProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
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
    val byLabel: Map<SiftLabel, List<SiftItem>> = emptyMap(),
    val scannedCount: Int = 0
) {
    fun of(label: SiftLabel): List<SiftItem> = byLabel[label].orEmpty()
}

data class SiftFolder(val count: Int = 0, val bytes: Long = 0L)

/**
 * Looks at every photo and video once and remembers what it found.
 *
 * Each photo, and several frames of each video, goes through the nudity detector and
 * every classifier that is switched on (see [SiftModels]). Files already checked are skipped until they change.
 * It only labels. It never moves or deletes anything by itself.
 */
object SiftScanner {
    private const val TAG = "SiftScanner"

    /** The groups, in the order they are shown. */
    val LABELS = listOf(SiftLabel.SEXUAL, SiftLabel.NUDITY, SiftLabel.UNDERWEAR, SiftLabel.INTIMATE, SiftLabel.DRAWN)

    /** Albums made by earlier test builds. Still listed when they hold something. */
    val OLD_FOLDERS = listOf("Sift Explicit", "Sift Suggestive")

    private const val PREFS = "sift"
    private const val KEY_COUPLES = "couples"
    private const val KEY_SCANNED_WITH = "scanned_with"

    enum class Problem { NONE, FAILED }

    data class State(
        val running: Boolean = false,
        /** Waiting because the phone is being used right now. */
        val paused: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val problem: Problem = Problem.NONE,
        /** Goes up every time saved results change, so screens know to read them again. */
        val revision: Int = 0
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The scan has one thread of its own at background priority, so scrolling the gallery wins
     * over it. The models' helper threads are started from it and take the same priority.
     */
    private val scanDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            work.run()
        }, "sift-scan").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /** The scan waits this long after the last touch before it carries on. */
    private const val QUIET_MS = 2_500L

    @Volatile
    private var lastTouch = 0L

    /** Called on every touch, so the scan can step aside while the phone is being used. */
    fun touched() {
        lastTouch = android.os.SystemClock.elapsedRealtime()
    }

    private suspend fun waitUntilQuiet() {
        if (android.os.SystemClock.elapsedRealtime() - lastTouch >= QUIET_MS) return
        _state.value = _state.value.copy(paused = true)
        try {
            while (android.os.SystemClock.elapsedRealtime() - lastTouch < QUIET_MS) delay(300)
        } finally {
            _state.value = _state.value.copy(paused = false)
        }
    }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var job: Job? = null

    /** Album name used when the person sorts a group into its folder. */
    fun folderFor(label: SiftLabel): String? = when (label) {
        SiftLabel.SEXUAL -> "Sift Sexual"
        SiftLabel.NUDITY -> "Sift Nudity"
        SiftLabel.UNDERWEAR -> "Sift Underwear"
        SiftLabel.INTIMATE -> "Sift Couples"
        SiftLabel.DRAWN -> "Sift Drawings"
        SiftLabel.FINE -> null
    }

    val FOLDERS: List<String> = LABELS.mapNotNull { folderFor(it) }

    fun isSiftFolder(bucket: String?): Boolean = bucket != null && (bucket in FOLDERS || bucket in OLD_FOLDERS)

    /** Couple photos (flagged, but nobody undressed) are left alone unless this is on. */
    fun includeCouples(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_COUPLES, false)

    fun setIncludeCouples(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_COUPLES, on).apply()
        bumpRevision()
    }

    /** True when saved results were made with a different set of models than is on now. */
    fun modelsChanged(context: Context): Boolean {
        val used = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SCANNED_WITH, null)
            ?: return false
        return used != SiftModels.signature(SiftModels.active(context))
    }

    fun bumpRevision() {
        _state.value = _state.value.let { it.copy(revision = it.revision + 1) }
    }

    @Synchronized
    fun start(context: Context, rescanEverything: Boolean = false) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch(scanDispatcher) {
            try {
                run(app, rescanEverything)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Scan failed", t)
                _state.value = _state.value.copy(problem = Problem.FAILED)
            } finally {
                _state.value = _state.value.let {
                    it.copy(running = false, paused = false, revision = it.revision + 1)
                }
            }
        }
    }

    private val downloadJobs = HashMap<SiftModel, Job>()

    /** Fetches a classifier in the background; progress is in [SiftModels.downloads]. */
    @Synchronized
    fun downloadModel(context: Context, model: SiftModel) {
        val app = context.applicationContext
        downloadJobs[model] = scope.launch {
            SiftModels.download(app, model)
            bumpRevision()
        }
    }

    @Synchronized
    fun cancelDownload(model: SiftModel) {
        downloadJobs.remove(model)?.cancel()
    }

    /** Deletes a downloaded model; not while a scan is using it. */
    fun deleteModel(context: Context, model: SiftModel) {
        if (_state.value.running) return
        SiftModels.delete(context.applicationContext, model)
        bumpRevision()
    }

    fun setModelEnabled(context: Context, model: SiftModel, enabled: Boolean) {
        SiftModels.setEnabled(context.applicationContext, model, enabled)
        bumpRevision()
    }

    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(context: Context, rescanEverything: Boolean) {
        val active = SiftModels.active(context)
        val signature = SiftModels.signature(active)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.value = _state.value.copy(running = true, done = 0, total = 0, problem = Problem.NONE)

        val db = DatabaseProvider.getDatabase(context)
        val store = SiftStore.get(context)
        if (rescanEverything) store.clear()
        // Results are only comparable when they were made with the same models.
        if (rescanEverything || withContext(Dispatchers.IO) { store.all().isEmpty() }) {
            prefs.edit().putString(KEY_SCANNED_WITH, signature).apply()
        }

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

        val pending = ArrayList<SiftStore.Row>(64)
        val models = SiftModels.Session(context, active)
        try {
            for ((index, m) in todo.withIndex()) {
                kotlin.coroutines.coroutineContext.ensureActive()
                waitUntilQuiet()
                val scores: SiftClassifier.Scores? = try {
                    if (!m.isVideo) analyse(models, loadImage(context, m)) else videoScores(context, models, m)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Could not read ${m.name}: ${t.message}")
                    null
                }
                // An unreadable file is saved as "fine" so it is not tried again on every scan.
                val s = scores ?: SiftClassifier.Scores()
                pending += SiftStore.Row(m.id, s, m.dateModified, m.size, false)
                if (pending.size >= 20) {
                    val batch = ArrayList(pending)
                    pending.clear()
                    withContext(Dispatchers.IO) { store.upsert(batch) }
                    _state.value = _state.value.let { it.copy(done = index + 1, revision = it.revision + 1) }
                } else {
                    _state.value = _state.value.copy(done = index + 1)
                }
            }
        } finally {
            withContext(NonCancellable) {
                if (pending.isNotEmpty()) withContext(Dispatchers.IO) { store.upsert(pending) }
                models.close()
            }
        }
        _state.value = _state.value.copy(done = todo.size)
    }

    private fun analyse(models: SiftModels.Session, bitmap: Bitmap?): SiftClassifier.Scores? {
        if (bitmap == null) return null
        return try {
            models.analyse(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private suspend fun loadImage(context: Context, m: CoreMediaEntity): Bitmap? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(m.uriString)
        if (uri.scheme == "content") {
            runCatching { context.contentResolver.loadThumbnail(uri, Size(640, 640), null) }.getOrNull()
                ?.let { return@withContext it }
        }
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(m.filePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 320 && bounds.outHeight / (sample * 2) >= 320) sample *= 2
            BitmapFactory.decodeFile(m.filePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private suspend fun videoScores(
        context: Context,
        models: SiftModels.Session,
        m: CoreMediaEntity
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
                                640,
                                640
                            )
                        }.getOrNull()
                    }
                    analyse(models, frame)?.let { frames += it }
                }
            }
        } finally {
            withContext(Dispatchers.IO) { runCatching { retriever.release() } }
        }
        if (frames.isEmpty()) {
            // Last try: the still picture Android keeps for the video.
            val thumb = withContext(Dispatchers.IO) {
                if (uri.scheme == "content") {
                    runCatching { context.contentResolver.loadThumbnail(uri, Size(640, 640), null) }.getOrNull()
                } else null
            }
            analyse(models, thumb)?.let { frames += it }
        }
        return if (frames.isEmpty()) null else SiftClassifier.combineFrames(frames)
    }

    /** Flagged items that are still where they were (not yet sorted, not in the trash). */
    suspend fun results(context: Context, sensitivity: SiftSensitivity): SiftResults = withContext(Dispatchers.IO) {
        val rows = SiftStore.get(context).all()
        val couples = includeCouples(context)
        val flagged = rows.filter { !it.cleared }
            .map { it to SiftClassifier.label(it.scores, sensitivity, couples) }
            .filter { it.second != SiftLabel.FINE }
        if (flagged.isEmpty()) return@withContext SiftResults(scannedCount = rows.size)
        val media = DatabaseProvider.getDatabase(context).mediaDao()
            .getMediaByIdsListChunked(flagged.map { it.first.mediaId })
            .associateBy { it.id }
        val out = HashMap<SiftLabel, ArrayList<SiftItem>>()
        for ((row, label) in flagged) {
            val m = media[row.mediaId] ?: continue
            if (m.bucketName == BucketNames.TRASH || isSiftFolder(m.bucketName)) continue
            out.getOrPut(label) { ArrayList() } += SiftItem(m.id, Uri.parse(m.uriString), m.isVideo, m.size, row.scores)
        }
        for ((label, list) in out) list.sortByDescending { it.scores.of(label) }
        SiftResults(out, rows.size)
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
