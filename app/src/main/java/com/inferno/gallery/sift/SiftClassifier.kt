package com.inferno.gallery.sift

/** What Sift thinks a photo or video is. */
enum class SiftLabel { FINE, SUGGESTIVE, EXPLICIT }

/** How sure Sift must be before it flags something. A lower bar flags more. */
enum class SiftSensitivity(val threshold: Float) {
    RELAXED(0.70f),
    BALANCED(0.50f),
    STRICT(0.35f)
}

/**
 * Turns the raw answers of Sift's two models into one label.
 *
 * 1. A nudity detector (NudeNet 320n) that finds exposed body parts in the picture.
 * 2. An adult-content classifier (ViT, five classes: drawings, hentai, neutral, porn, sexy).
 *
 * Both are trained for this job. Everything runs on the phone.
 * This object is plain maths with no Android classes, so it can be unit tested.
 */
object SiftClassifier {

    /** Output order of the nudity detector. */
    val DETECTOR_LABELS = listOf(
        "FEMALE_GENITALIA_COVERED",
        "FACE_FEMALE",
        "BUTTOCKS_EXPOSED",
        "FEMALE_BREAST_EXPOSED",
        "FEMALE_GENITALIA_EXPOSED",
        "MALE_BREAST_EXPOSED",
        "ANUS_EXPOSED",
        "FEET_EXPOSED",
        "BELLY_COVERED",
        "FEET_COVERED",
        "ARMPITS_COVERED",
        "ARMPITS_EXPOSED",
        "FACE_MALE",
        "BELLY_EXPOSED",
        "MALE_GENITALIA_EXPOSED",
        "ANUS_COVERED",
        "FEMALE_BREAST_COVERED",
        "BUTTOCKS_COVERED"
    )

    /** Finding one of these is nudity by itself. */
    private val NUDE_PARTS = setOf(
        "BUTTOCKS_EXPOSED",
        "FEMALE_BREAST_EXPOSED",
        "FEMALE_GENITALIA_EXPOSED",
        "MALE_GENITALIA_EXPOSED",
        "ANUS_EXPOSED"
    )

    /** These are not nudity, but they show there is a body with bare skin in the picture. */
    private val BARE_SKIN_PARTS = NUDE_PARTS + setOf("MALE_BREAST_EXPOSED", "BELLY_EXPOSED")

    /** A detection weaker than this is ignored. Ordinary photos gave stray hits up to 0.23. */
    const val MIN_DETECTION = 0.25f

    /** Output order of the classifier. */
    const val CLASS_DRAWINGS = 0
    const val CLASS_HENTAI = 1
    const val CLASS_NEUTRAL = 2
    const val CLASS_PORN = 3
    const val CLASS_SEXY = 4
    const val CLASS_COUNT = 5

    /** What the detector saw: the strongest nude part, and the strongest sign of bare skin. */
    data class Parts(val nude: Float, val bareSkin: Float)

    /** Share of the decision that went to "explicit" and to "suggestive", each 0..1. */
    data class Scores(val explicit: Float, val suggestive: Float) {
        val flagged: Float get() = (explicit + suggestive).coerceAtMost(1f)
    }

    /** [strongest] holds, per detector label, the strongest detection in the picture. */
    fun parts(strongest: FloatArray): Parts {
        var nude = 0f
        var skin = 0f
        for (i in 0 until minOf(strongest.size, DETECTOR_LABELS.size)) {
            val v = strongest[i]
            if (v < MIN_DETECTION) continue
            val name = DETECTOR_LABELS[i]
            if (name in NUDE_PARTS && v > nude) nude = v
            if (name in BARE_SKIN_PARTS && v > skin) skin = v
        }
        return Parts(nude, skin)
    }

    fun softmax(logits: FloatArray): FloatArray {
        if (logits.isEmpty()) return logits
        val top = logits.max()
        val e = DoubleArray(logits.size) { kotlin.math.exp((logits[it] - top).toDouble()) }
        val sum = e.sum()
        return FloatArray(logits.size) { (e[it] / sum).toFloat() }
    }

    /**
     * Explicit when the detector finds a nude part, or the classifier says hentai, or the
     * classifier says porn and the detector at least sees bare skin.
     *
     * "Porn" with no bare skin anywhere is kept, but only as suggestive: in tests the
     * classifier called a clothed couple porn, and the detector is what caught that.
     */
    fun combine(classes: FloatArray, parts: Parts): Scores {
        val porn = classes.getOrElse(CLASS_PORN) { 0f }
        val hentai = classes.getOrElse(CLASS_HENTAI) { 0f }
        val sexy = classes.getOrElse(CLASS_SEXY) { 0f }
        val pornCounts = parts.bareSkin >= MIN_DETECTION
        val explicit = maxOf(parts.nude, hentai, if (pornCounts) porn + hentai else 0f).coerceIn(0f, 1f)
        val flagged = maxOf(explicit, porn + hentai + sexy).coerceIn(0f, 1f)
        return Scores(explicit, flagged - explicit)
    }

    /** A video is judged by its worst frame. */
    fun combineFrames(frames: List<Scores>): Scores {
        if (frames.isEmpty()) return Scores(0f, 0f)
        val explicit = frames.maxOf { it.explicit }
        val flagged = frames.maxOf { it.flagged }
        return Scores(explicit, (flagged - explicit).coerceAtLeast(0f))
    }

    fun label(scores: Scores, sensitivity: SiftSensitivity): SiftLabel = when {
        scores.explicit >= sensitivity.threshold -> SiftLabel.EXPLICIT
        scores.flagged >= sensitivity.threshold -> SiftLabel.SUGGESTIVE
        else -> SiftLabel.FINE
    }

    /** Where in a video to look, as shares of its length. Short clips get fewer looks. */
    fun framePositions(durationMs: Long): List<Float> = when {
        durationMs <= 0L -> listOf(0f)
        durationMs < 3_000L -> listOf(0.5f)
        durationMs < 15_000L -> listOf(0.15f, 0.5f, 0.85f)
        else -> listOf(0.08f, 0.25f, 0.42f, 0.58f, 0.75f, 0.92f)
    }
}
