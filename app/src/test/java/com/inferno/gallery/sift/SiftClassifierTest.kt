package com.inferno.gallery.sift

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiftClassifierTest {

    private fun axis(i: Int, n: Int = 8) = FloatArray(n).also { it[i] = 1f }

    private fun mix(vararg parts: Pair<Int, Float>): FloatArray {
        val v = FloatArray(8)
        for ((i, w) in parts) v[i] = w
        val len = kotlin.math.sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(8) { v[it] / len }
    }

    // Explicit descriptions point along axis 0, suggestive along 1, everything else along 2 and 3.
    private val bank = SiftClassifier.PromptBank(
        explicit = listOf(axis(0)),
        suggestive = listOf(axis(1)),
        fine = listOf(axis(2), axis(3))
    )

    @Test
    fun pictureCloseToExplicitDescriptionsIsExplicit() {
        val s = SiftClassifier.score(mix(0 to 1f, 2 to 0.7f), bank)
        assertTrue(s.explicit > 0.9f)
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun pictureCloseToSuggestiveDescriptionsIsSuggestive() {
        val s = SiftClassifier.score(mix(1 to 1f, 3 to 0.7f), bank)
        assertEquals(SiftLabel.SUGGESTIVE, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun ordinaryPictureIsFine() {
        val s = SiftClassifier.score(mix(2 to 1f, 0 to 0.6f, 1 to 0.6f), bank)
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.STRICT))
    }

    @Test
    fun explicitAndSuggestiveTogetherStillFlag() {
        // Neither class wins alone, but together they pass the bar: flagged as suggestive.
        val s = SiftClassifier.score(mix(0 to 1f, 1 to 1f, 2 to 0.98f), bank)
        assertTrue(s.explicit < 0.5f)
        assertEquals(SiftLabel.SUGGESTIVE, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun pictureThatLooksLikeNothingOnTheListsIsFine() {
        // Barely related to anything: "explicit" is the least bad match but far too weak.
        val s = SiftClassifier.score(mix(0 to 0.15f, 2 to 0.05f, 6 to 1f), bank)
        assertEquals(SiftClassifier.Scores(0f, 0f), s)
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.STRICT))
    }

    @Test
    fun descriptionListsAreConcreteAndNotEmpty() {
        assertTrue(SiftClassifier.EXPLICIT_PROMPTS.size >= 6)
        assertTrue(SiftClassifier.SUGGESTIVE_PROMPTS.size >= 6)
        assertTrue(SiftClassifier.FINE_PROMPTS.size > SiftClassifier.EXPLICIT_PROMPTS.size * 3)
        assertTrue("pornography" !in SiftClassifier.EXPLICIT_PROMPTS)
    }

    @Test
    fun stricterSettingFlagsMore() {
        val s = SiftClassifier.Scores(explicit = 0.40f, suggestive = 0.05f)
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.RELAXED))
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.BALANCED))
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.STRICT))
    }

    @Test
    fun videoIsJudgedByItsWorstFrame() {
        val frames = listOf(
            SiftClassifier.Scores(0.02f, 0.03f),
            SiftClassifier.Scores(0.85f, 0.05f),
            SiftClassifier.Scores(0.01f, 0.60f)
        )
        val s = SiftClassifier.combineFrames(frames)
        assertEquals(0.85f, s.explicit, 1e-6f)
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.BALANCED))
        assertEquals(SiftClassifier.Scores(0f, 0f), SiftClassifier.combineFrames(emptyList()))
    }

    @Test
    fun scoresAreSharesOfOne() {
        val s = SiftClassifier.score(mix(0 to 0.3f, 1 to 0.5f, 2 to 0.4f, 5 to 0.9f), bank)
        assertTrue(s.explicit in 0f..1f && s.suggestive in 0f..1f && s.flagged <= 1f)
    }

    @Test
    fun longVideosGetMoreLooksThanShortOnes() {
        assertEquals(1, SiftClassifier.framePositions(2_000).size)
        assertEquals(3, SiftClassifier.framePositions(10_000).size)
        assertEquals(6, SiftClassifier.framePositions(120_000).size)
        assertTrue(SiftClassifier.framePositions(120_000).all { it in 0f..1f })
    }
}
