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

/**
 * Sift's two models.
 *
 * - Nudity detector: NudeNet 320n by notAI-tech. Small, so it ships inside the app.
 * - Adult-content classifier: nsfw-image-detector (ViT-base, 5 classes) by LukeJacob2023, in the
 *   8-bit ONNX build published by onnx-community. 87 MB, downloaded once and checked by SHA-256.
 */
object SiftModels {
    private const val TAG = "SiftModels"

    const val DETECTOR_ASSET = "models/nudenet_320n.onnx"
    private const val DETECTOR_SIZE = 320

    const val CLASSIFIER_URL =
        "https://huggingface.co/onnx-community/nsfw-image-detector-ONNX/resolve/" +
            "6626debca038a8f7aa1729b1eaee3bd4eb929ad6/onnx/model_quantized.onnx"
    const val CLASSIFIER_SHA256 = "10354606f3442d24308c0a37d1fd6205ab7ce7bf31669e186a4fc5cf7f51b455"
    const val CLASSIFIER_BYTES = 87_348_425L
    private const val CLASSIFIER_FILE = "nsfw_vit_q8.onnx"
    private const val CLASSIFIER_SIZE = 224

    data class Download(val running: Boolean = false, val percent: Int = 0, val failed: Boolean = false)

    private val _download = MutableStateFlow(Download())
    val download: StateFlow<Download> = _download.asStateFlow()

    private fun classifierFile(context: Context) =
        File(File(context.filesDir, "sift_models").apply { mkdirs() }, CLASSIFIER_FILE)

    fun isReady(context: Context): Boolean =
        classifierFile(context).let { it.exists() && it.length() == CLASSIFIER_BYTES }

    /** Removes the downloaded classifier. Sift asks for it again the next time it is needed. */
    fun deleteClassifier(context: Context) {
        if (_download.value.running) return
        classifierFile(context).delete()
        _download.value = Download()
    }

    /** Downloads the classifier. Safe to call again; it does nothing when the file is there. */
    suspend fun downloadClassifier(context: Context) = withContext(Dispatchers.IO) {
        if (isReady(context) || _download.value.running) return@withContext
        _download.value = Download(running = true)
        val target = classifierFile(context)
        val temp = File(target.parentFile, "$CLASSIFIER_FILE.tmp")
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder().url(CLASSIFIER_URL)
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
                            val percent = ((done * 100) / CLASSIFIER_BYTES).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                _download.value = Download(running = true, percent = percent)
                            }
                        }
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!sha.equals(CLASSIFIER_SHA256, ignoreCase = true)) {
                throw java.io.IOException("The downloaded model failed its checksum")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) throw java.io.IOException("Could not save the model")
            _download.value = Download(percent = 100)
        } catch (e: kotlinx.coroutines.CancellationException) {
            temp.delete()
            _download.value = Download()
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Model download failed", t)
            temp.delete()
            _download.value = Download(failed = true)
        }
    }

    /** Both models loaded and ready. Use from one thread at a time, and close when done. */
    class Session(context: Context) : AutoCloseable {
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        private val detector: OrtSession
        private val classifier: OrtSession
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        private val detectorPixels = IntArray(DETECTOR_SIZE * DETECTOR_SIZE)
        private val detectorInput = FloatArray(3 * DETECTOR_SIZE * DETECTOR_SIZE)
        private val classifierPixels = IntArray(CLASSIFIER_SIZE * CLASSIFIER_SIZE)
        private val classifierInput = FloatArray(3 * CLASSIFIER_SIZE * CLASSIFIER_SIZE)

        init {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            fun options() = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                addConfigEntry("session.intra_op.allow_spinning", "0")
            }
            val detectorBytes = context.assets.open(DETECTOR_ASSET).use { it.readBytes() }
            detector = options().use { env.createSession(detectorBytes, it) }
            classifier = try {
                options().use { env.createSession(classifierFile(context).absolutePath, it) }
            } catch (t: Throwable) {
                detector.close()
                throw t
            }
        }

        fun analyse(source: Bitmap): SiftClassifier.Scores {
            val bitmap = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return SiftClassifier.Scores(0f, 0f)
            } else source
            return try {
                SiftClassifier.combine(classify(bitmap), detect(bitmap))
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

        /** The classifier wants the whole picture squeezed to 224 by 224, values -1..1. */
        private fun classify(bitmap: Bitmap): FloatArray {
            val small = Bitmap.createScaledBitmap(bitmap, CLASSIFIER_SIZE, CLASSIFIER_SIZE, true)
            try {
                fill(small, classifierPixels, classifierInput, CLASSIFIER_SIZE, mean = 0.5f, std = 0.5f)
            } finally {
                if (small !== bitmap) small.recycle()
            }
            val shape = longArrayOf(1, 3, CLASSIFIER_SIZE.toLong(), CLASSIFIER_SIZE.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(classifierInput), shape).use { tensor ->
                classifier.run(mapOf(classifier.inputNames.first() to tensor)).use { result ->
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
            runCatching { classifier.close() }
        }
    }
}
