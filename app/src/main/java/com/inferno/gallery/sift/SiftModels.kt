package com.inferno.gallery.sift

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A downloadable adult-content classifier. The person picks which ones Sift uses. */
enum class SiftModel(
    val id: String,
    val title: String,
    val fileName: String,
    val url: String,
    val sha256: String,
    val bytes: Long,
    val inputSize: Int,
    val kind: SiftVoteKind,
    val sizeText: String,
    val architecture: String,
    val license: String,
    val links: List<Pair<String, String>>
) {
    FIVE_CLASS(
        "five", "NSFW detector (5 classes)", "nsfw_vit_q8.onnx",
        "https://huggingface.co/onnx-community/nsfw-image-detector-ONNX/resolve/6626debca038a8f7aa1729b1eaee3bd4eb929ad6/onnx/model_quantized.onnx",
        "10354606f3442d24308c0a37d1fd6205ab7ce7bf31669e186a4fc5cf7f51b455", 87_348_425L, 224,
        SiftVoteKind.FIVE_CLASS, "87 MB", "ViT-B/16, 224 px, 8-bit", "Apache-2.0 (LukeJacob2023)",
        listOf(
            "ONNX build (HF)" to "https://huggingface.co/onnx-community/nsfw-image-detector-ONNX",
            "Model Card" to "https://huggingface.co/LukeJacob2023/nsfw-image-detector"
        )
    ),
    FALCONSAI(
        "falcon", "Falconsai NSFW detection", "falconsai_vit_q8.onnx",
        "https://huggingface.co/onnx-community/nsfw_image_detection-ONNX/resolve/1ceb3c7fe1e9f3f2507e6df577437f23a9149fd5/onnx/model_quantized.onnx",
        "d9afb1e057104e6cc8616d174f0f6a8b8b0389c839eea7d5efa4bdf1a77efd27", 87_333_629L, 224,
        SiftVoteKind.NSFW_SECOND, "87 MB", "ViT-B/16, 224 px, 8-bit", "Apache-2.0 (Falconsai)",
        listOf(
            "ONNX build (HF)" to "https://huggingface.co/onnx-community/nsfw_image_detection-ONNX",
            "Model Card" to "https://huggingface.co/Falconsai/nsfw_image_detection"
        )
    ),
    ADAMCODD(
        "adam", "AdamCodd NSFW detector", "adamcodd_vit384_q8.onnx",
        "https://huggingface.co/AdamCodd/vit-base-nsfw-detector/resolve/8587de998f441aac03fdd57a85d2e4cb808c7d64/onnx/model_quantized.onnx",
        "432763a6899ebc418c55f784b98f90565e5fc694c778d2ffcb0294b12f6a7404", 88_500_985L, 384,
        SiftVoteKind.NSFW_SECOND, "89 MB", "ViT-B/16, 384 px, 8-bit", "Apache-2.0 (AdamCodd)",
        listOf("Model Card" to "https://huggingface.co/AdamCodd/vit-base-nsfw-detector")
    ),
    FREEPIK(
        "freepik", "Freepik NSFW detector (4 levels)", "freepik_eva448_q8.onnx",
        "https://huggingface.co/doppeltilde/nsfw_image_detector-ONNX/resolve/ee48dc9aac238b7496f5e5f41a5a726022e249ed/onnx/model_quantized.onnx",
        "b0063a2e02ca65d11b09914841df4354a8140d80265a583e09e61ea2c826d29d", 90_543_085L, 448,
        SiftVoteKind.FOUR_LEVELS, "91 MB", "EVA02-B/14, 448 px, 8-bit", "MIT (Freepik)",
        listOf(
            "ONNX build (HF)" to "https://huggingface.co/doppeltilde/nsfw_image_detector-ONNX",
            "Model Card" to "https://huggingface.co/Freepik/nsfw_image_detector"
        )
    ),
    MARQO(
        "marqo", "Marqo NSFW detection (small)", "marqo_vit384.onnx",
        "https://huggingface.co/ICIJ/nsfw-image-detection-384-onnx/resolve/4f63fac119fb24a9d98393e57549b1427530ca52/marqo-nsfw-384.onnx",
        "50256dde930a4ceeb8953246ba7345158e02cc0a201a173402ab3e6e3a76f40a", 22_450_955L, 384,
        SiftVoteKind.NSFW_FIRST, "22 MB", "ViT-Tiny/16, 384 px", "Apache-2.0 (Marqo)",
        listOf(
            "ONNX build (HF)" to "https://huggingface.co/ICIJ/nsfw-image-detection-384-onnx",
            "Model Card" to "https://huggingface.co/Marqo/nsfw-image-detection-384"
        )
    )
}

/**
 * Sift's models.
 *
 * - Nudity detector: NudeNet 320n by notAI-tech. Small, so it ships inside the app and is
 *   always used.
 * - Adult-content classifiers ([SiftModel]): optional. Each is downloaded once, checked by
 *   SHA-256, and can be switched on and off. Sift averages the ones that are on.
 */
object SiftModels {
    private const val TAG = "SiftModels"
    private const val PREFS = "sift"

    const val DETECTOR_ASSET = "models/nudenet_320n.onnx"

    /** Cheapest to run first; the first one that is on does the quick look at every picture. */
    val QUICKEST_FIRST = listOf(
        SiftModel.MARQO, SiftModel.FIVE_CLASS, SiftModel.FALCONSAI, SiftModel.ADAMCODD, SiftModel.FREEPIK
    )
    private const val DETECTOR_SIZE = 320

    data class Download(val running: Boolean = false, val percent: Int = 0, val failed: Boolean = false)

    private val _downloads = MutableStateFlow<Map<SiftModel, Download>>(emptyMap())
    val downloads: StateFlow<Map<SiftModel, Download>> = _downloads.asStateFlow()

    private fun setDownload(model: SiftModel, d: Download) {
        synchronized(this) { _downloads.value = _downloads.value + (model to d) }
    }

    private fun file(context: Context, model: SiftModel) =
        File(File(context.filesDir, "sift_models").apply { mkdirs() }, model.fileName)

    fun isReady(context: Context, model: SiftModel): Boolean =
        file(context, model).let { it.exists() && it.length() == model.bytes }

    fun isEnabled(context: Context, model: SiftModel): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("model_${model.id}", true)

    fun setEnabled(context: Context, model: SiftModel, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("model_${model.id}", enabled).apply()
    }

    /** The classifiers a scan will use: downloaded and switched on. */
    fun active(context: Context): List<SiftModel> =
        SiftModel.entries.filter { isReady(context, it) && isEnabled(context, it) }

    /** Names the set of models, so Sift can tell when old results were made with another set. */
    fun signature(models: List<SiftModel>): String = "nudenet+" + models.joinToString("+") { it.id }

    /** Removes a downloaded classifier. */
    fun delete(context: Context, model: SiftModel) {
        if (_downloads.value[model]?.running == true) return
        file(context, model).delete()
        setDownload(model, Download())
    }

    /** Downloads one classifier. Safe to call again; it does nothing when the file is there. */
    suspend fun download(context: Context, model: SiftModel) = withContext(Dispatchers.IO) {
        if (isReady(context, model) || _downloads.value[model]?.running == true) return@withContext
        setDownload(model, Download(running = true))
        val target = file(context, model)
        val temp = File(target.parentFile, "${model.fileName}.tmp")
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder().url(model.url)
                .header("User-Agent", "SiftGallery-ModelDownloader/1.0").build()
            val digest = MessageDigest.getInstance("SHA-256")
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
                val body = response.body ?: throw java.io.IOException("Empty answer")
                var done = 0L
                var lastPercent = -1
                body.byteStream().use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            val percent = ((done * 100) / model.bytes).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                setDownload(model, Download(running = true, percent = percent))
                            }
                        }
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!sha.equals(model.sha256, ignoreCase = true)) {
                throw java.io.IOException("The downloaded model failed its checksum")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) throw java.io.IOException("Could not save the model")
            setDownload(model, Download(percent = 100))
        } catch (e: kotlinx.coroutines.CancellationException) {
            temp.delete()
            setDownload(model, Download())
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Model download failed: ${model.id}", t)
            temp.delete()
            setDownload(model, Download(failed = true))
        }
    }

    /** The detector plus the given classifiers, loaded and ready. Close it when the scan ends. */
    class Session(context: Context, val models: List<SiftModel>) : AutoCloseable {
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        private val detector: OrtSession
        private val classifiers = ArrayList<Pair<SiftModel, OrtSession>>()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        private val detectorPixels = IntArray(DETECTOR_SIZE * DETECTOR_SIZE)
        private val detectorInput = FloatArray(3 * DETECTOR_SIZE * DETECTOR_SIZE)
        private val pixelBuffers = HashMap<Int, IntArray>()
        private val inputBuffers = HashMap<Int, FloatArray>()

        init {
            // Two cores at most, so the rest stay free for the screen.
            val threads = 2
            fun options(saveMemory: Boolean) = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                addConfigEntry("session.intra_op.allow_spinning", "0")
                if (saveMemory) {
                    // Several large models are open at once; give memory back between pictures.
                    setCPUArenaAllocator(false)
                    setMemoryPatternOptimization(false)
                }
            }
            val detectorBytes = context.assets.open(DETECTOR_ASSET).use { it.readBytes() }
            detector = options(false).use { env.createSession(detectorBytes, it) }
            try {
                for (m in models.sortedBy { QUICKEST_FIRST.indexOf(it) }) {
                    val session = options(models.size > 1).use {
                        env.createSession(file(context, m).absolutePath, it)
                    }
                    classifiers += m to session
                }
            } catch (t: Throwable) {
                close()
                throw t
            }
        }

        fun analyse(source: Bitmap): SiftClassifier.Scores {
            val bitmap = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return SiftClassifier.Scores()
            } else source
            return try {
                val parts = detect(bitmap)
                val votes = ArrayList<SiftClassifier.Vote>(classifiers.size)
                val others = ArrayList<SiftClassifier.Vote>(classifiers.size)
                var five: FloatArray? = null
                // Quickest model first. The slower ones only look when it, or the detector,
                // sees anything at all.
                for ((index, entry) in classifiers.withIndex()) {
                    val (model, session) = entry
                    val shares = classify(session, model.inputSize, bitmap)
                    val vote = SiftClassifier.vote(model.kind, shares)
                    votes += vote
                    if (model.kind == SiftVoteKind.FIVE_CLASS) five = shares else others += vote
                    if (index == 0 && !SiftClassifier.needsFullLook(parts, vote)) break
                }
                SiftClassifier.combine(parts, votes, five, others)
            } finally {
                if (bitmap !== source) bitmap.recycle()
            }
        }

        /** NudeNet wants the picture in the top-left of a black square, 320 by 320, values 0..1. */
        private fun detect(bitmap: Bitmap): SiftClassifier.Parts {
            val square = Bitmap.createBitmap(DETECTOR_SIZE, DETECTOR_SIZE, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(square)
                canvas.drawColor(Color.BLACK)
                val scale = DETECTOR_SIZE.toFloat() / maxOf(bitmap.width, bitmap.height)
                val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
                canvas.drawBitmap(bitmap, null, Rect(0, 0, w, h), paint)
                fill(square, detectorPixels, detectorInput, DETECTOR_SIZE, mean = 0f, std = 1f)
            } finally {
                square.recycle()
            }
            val shape = longArrayOf(1, 3, DETECTOR_SIZE.toLong(), DETECTOR_SIZE.toLong())
            val strongest = FloatArray(SiftClassifier.DETECTOR_LABELS.size)
            OnnxTensor.createTensor(env, FloatBuffer.wrap(detectorInput), shape).use { tensor ->
                detector.run(mapOf(detector.inputNames.first() to tensor)).use { result ->
                    // Shape [1, 4 + labels, boxes]: four box numbers, then one score per label.
                    @Suppress("UNCHECKED_CAST")
                    val rows = (result[0].value as Array<Array<FloatArray>>)[0]
                    // Each box counts only for the label it is most sure of.
                    val labels = strongest.size
                    val boxes = rows.getOrNull(4)?.size ?: 0
                    if (rows.size >= 4 + labels) {
                        for (box in 0 until boxes) {
                            var best = 0
                            var top = rows[4][box]
                            for (label in 1 until labels) {
                                val v = rows[4 + label][box]
                                if (v > top) { top = v; best = label }
                            }
                            if (top > strongest[best]) strongest[best] = top
                        }
                    }
                }
            }
            return SiftClassifier.parts(strongest)
        }

        /** Every classifier wants the whole picture squeezed to a square, values -1..1. */
        private fun classify(session: OrtSession, size: Int, bitmap: Bitmap): FloatArray {
            val pixels = pixelBuffers.getOrPut(size) { IntArray(size * size) }
            val input = inputBuffers.getOrPut(size) { FloatArray(3 * size * size) }
            val small = Bitmap.createScaledBitmap(bitmap, size, size, true)
            try {
                fill(small, pixels, input, size, mean = 0.5f, std = 0.5f)
            } finally {
                if (small !== bitmap) small.recycle()
            }
            val shape = longArrayOf(1, 3, size.toLong(), size.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val logits = (result[0].value as Array<FloatArray>)[0]
                    return SiftClassifier.softmax(logits)
                }
            }
        }

        private fun fill(bitmap: Bitmap, pixels: IntArray, out: FloatArray, size: Int, mean: Float, std: Float) {
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            val plane = size * size
            for (i in 0 until plane) {
                val p = pixels[i]
                out[i] = (((p shr 16) and 0xFF) / 255f - mean) / std
                out[i + plane] = (((p shr 8) and 0xFF) / 255f - mean) / std
                out[i + 2 * plane] = ((p and 0xFF) / 255f - mean) / std
            }
        }

        override fun close() {
            runCatching { detector.close() }
            for ((_, s) in classifiers) runCatching { s.close() }
            classifiers.clear()
        }
    }
}
