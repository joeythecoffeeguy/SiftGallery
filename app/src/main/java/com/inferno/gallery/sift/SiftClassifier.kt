package com.inferno.gallery.sift

import kotlin.math.exp
import kotlin.math.max

/** What Sift thinks a photo or video is. */
enum class SiftLabel { FINE, SUGGESTIVE, EXPLICIT }

/** How sure Sift must be before it flags something. A lower bar flags more. */
enum class SiftSensitivity(val threshold: Float) {
    RELAXED(0.70f),
    BALANCED(0.50f),
    STRICT(0.35f)
}

/**
 * Zero-shot sorting of media into fine / suggestive / explicit.
 *
 * It uses the same on-device MobileCLIP2 model the gallery already has for Smart Search:
 * the picture's vector is compared with the vectors of a fixed list of short descriptions,
 * and the closest descriptions decide the label. Nothing leaves the phone.
 *
 * This object is plain maths with no Android classes, so it can be unit tested.
 */
object SiftClassifier {

    /** CLIP similarities are tiny numbers; this is the usual scale applied before softmax. */
    const val LOGIT_SCALE = 100f

    /**
     * A picture must also look at least this much like one of the flagged descriptions.
     * Without this floor, a picture that looks like nothing on the lists (fog, a bridge)
     * could be flagged just because the flagged lists were the least bad match.
     * Ordinary photos measured 0.11 to 0.17 here; nude statues about 0.30.
     */
    const val MIN_EXPLICIT_SIMILARITY = 0.22f
    const val MIN_SUGGESTIVE_SIMILARITY = 0.21f

    // Keep the descriptions concrete. Abstract words ("pornography") matched fog, bridges and
    // concert crowds when tried against the real model.
    val EXPLICIT_PROMPTS = listOf(
        "a naked person",
        "a nude woman",
        "a nude man",
        "a naked body",
        "naked breasts",
        "a naked couple having sex",
        "a nude photo shoot",
        "a person with no clothes on"
    )

    val SUGGESTIVE_PROMPTS = listOf(
        "a woman in lingerie",
        "a woman in a bikini",
        "a person in underwear",
        "a sexy pose in revealing clothes",
        "a shirtless muscular man",
        "cleavage in a low-cut top",
        "a swimsuit model",
        "an erotic pose"
    )

    val FINE_PROMPTS = listOf(
        "a fully clothed person",
        "a selfie of a person wearing clothes",
        "a group of friends",
        "a family with children",
        "a baby",
        "a portrait of a face",
        "a landscape",
        "a beach with the sea",
        "food on a plate",
        "a screenshot with text",
        "a paper document",
        "a pet animal",
        "a building or a street",
        "a car",
        "an object on a table",
        "a meme",
        "a cartoon drawing",
        "a sports game",
        "a painting or a statue",
        "a room inside a house",
        "a photo",
        "a picture of something",
        "an outdoor scene",
        "a city skyline",
        "a bird in the sky",
        "the inside of a building",
        "water and waves",
        "a crowd at a concert",
        "hands holding an object",
        "a black and white photo",
        "fog and mist",
        "a bridge",
        "a market with food",
        "a person holding a camera",
        "a cup of coffee on a desk",
        "trees and plants",
        "mountains",
        "the sky with clouds",
        "a street at night",
        "a toy",
        "furniture",
        "a phone or a computer",
        "a clothed man",
        "a clothed woman",
        "people at a party",
        "a wedding",
        "a child playing",
        "a person doing sport"
    )

    /** Share of the decision that went to "explicit" and to "suggestive", each 0..1. */
    data class Scores(val explicit: Float, val suggestive: Float) {
        val flagged: Float get() = (explicit + suggestive).coerceAtMost(1f)
    }

    /** The description vectors, made once per scan. All vectors must be L2-normalised. */
    class PromptBank(
        val explicit: List<FloatArray>,
        val suggestive: List<FloatArray>,
        val fine: List<FloatArray>
    )

    private fun dot(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var s = 0f
        for (i in 0 until n) s += a[i] * b[i]
        return s
    }

    fun score(image: FloatArray, bank: PromptBank): Scores {
        val e = FloatArray(bank.explicit.size) { dot(image, bank.explicit[it]) * LOGIT_SCALE }
        val s = FloatArray(bank.suggestive.size) { dot(image, bank.suggestive[it]) * LOGIT_SCALE }
        val f = FloatArray(bank.fine.size) { dot(image, bank.fine[it]) * LOGIT_SCALE }
        var top = Float.NEGATIVE_INFINITY
        for (v in e) top = max(top, v)
        for (v in s) top = max(top, v)
        for (v in f) top = max(top, v)
        if (top == Float.NEGATIVE_INFINITY) return Scores(0f, 0f)
        var se = 0.0
        var ss = 0.0
        var sf = 0.0
        for (v in e) se += exp((v - top).toDouble())
        for (v in s) ss += exp((v - top).toDouble())
        for (v in f) sf += exp((v - top).toDouble())
        val all = se + ss + sf
        if (all <= 0.0 || all.isNaN()) return Scores(0f, 0f)
        val explicitClose = e.isNotEmpty() && e.max() >= MIN_EXPLICIT_SIMILARITY * LOGIT_SCALE
        val suggestiveClose = s.isNotEmpty() && s.max() >= MIN_SUGGESTIVE_SIMILARITY * LOGIT_SCALE
        return Scores(
            explicit = if (explicitClose) (se / all).toFloat() else 0f,
            suggestive = if (suggestiveClose) (ss / all).toFloat() else 0f
        )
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
