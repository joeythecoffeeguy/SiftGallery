package com.inferno.gallery.sift

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiftClassifierTest {

    private fun detections(vararg hits: Pair<String, Float>): FloatArray {
        val out = FloatArray(SiftClassifier.DETECTOR_LABELS.size)
        for ((name, score) in hits) out[SiftClassifier.DETECTOR_LABELS.indexOf(name)] = score
        return out
    }

    private fun classes(drawings: Float = 0f, hentai: Float = 0f, neutral: Float = 0f, porn: Float = 0f, sexy: Float = 0f) =
        floatArrayOf(drawings, hentai, neutral, porn, sexy)

    private val nothingSeen = SiftClassifier.Parts(0f, 0f)

    @Test
    fun detectorLabelsMatchTheModel() {
        assertEquals(18, SiftClassifier.DETECTOR_LABELS.size)
        assertEquals(3, SiftClassifier.DETECTOR_LABELS.indexOf("FEMALE_BREAST_EXPOSED"))
        assertEquals(14, SiftClassifier.DETECTOR_LABELS.indexOf("MALE_GENITALIA_EXPOSED"))
        assertEquals(5, SiftClassifier.CLASS_COUNT)
    }

    @Test
    fun nudePartFoundByTheDetectorIsExplicitEvenWhenTheClassifierSaysNeutral() {
        // Measured on a nude statue: classifier neutral, detector 0.62.
        val parts = SiftClassifier.parts(detections("FEMALE_BREAST_EXPOSED" to 0.62f, "BELLY_EXPOSED" to 0.72f))
        val s = SiftClassifier.combine(classes(neutral = 1f), parts)
        assertEquals(0.62f, s.explicit, 1e-6f)
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.BALANCED))
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.RELAXED))
    }

    @Test
    fun weakStrayDetectionIsIgnored() {
        // Measured on an ordinary photo: a stray 0.23 hit.
        val parts = SiftClassifier.parts(detections("FEMALE_GENITALIA_EXPOSED" to 0.23f))
        assertEquals(nothingSeen, parts)
        val s = SiftClassifier.combine(classes(neutral = 1f), parts)
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.STRICT))
    }

    @Test
    fun coveredPartsAndFacesAreNotNudity() {
        val parts = SiftClassifier.parts(
            detections("FEMALE_BREAST_COVERED" to 0.9f, "BUTTOCKS_COVERED" to 0.8f, "FACE_FEMALE" to 0.95f, "FEET_EXPOSED" to 0.9f)
        )
        assertEquals(nothingSeen, parts)
    }

    @Test
    fun pornWithBareSkinIsExplicit() {
        val parts = SiftClassifier.parts(detections("BELLY_EXPOSED" to 0.5f))
        val s = SiftClassifier.combine(classes(porn = 0.95f, neutral = 0.05f), parts)
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun pornWithNoBareSkinAnywhereIsOnlySuggestive() {
        // Measured on a clothed wedding couple: classifier said porn 1.00, detector saw nothing.
        val s = SiftClassifier.combine(classes(porn = 1f), nothingSeen)
        assertEquals(0f, s.explicit, 1e-6f)
        assertEquals(SiftLabel.SUGGESTIVE, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun hentaiIsExplicitWithoutTheDetector() {
        val s = SiftClassifier.combine(classes(hentai = 0.9f, drawings = 0.1f), nothingSeen)
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun sexyIsSuggestive() {
        val s = SiftClassifier.combine(classes(sexy = 0.8f, neutral = 0.2f), nothingSeen)
        assertEquals(SiftLabel.SUGGESTIVE, SiftClassifier.label(s, SiftSensitivity.BALANCED))
    }

    @Test
    fun ordinaryPhotosAndDrawingsAreFine() {
        assertEquals(SiftLabel.FINE, SiftClassifier.label(SiftClassifier.combine(classes(neutral = 1f), nothingSeen), SiftSensitivity.STRICT))
        assertEquals(SiftLabel.FINE, SiftClassifier.label(SiftClassifier.combine(classes(drawings = 1f), nothingSeen), SiftSensitivity.STRICT))
    }

    @Test
    fun stricterSettingFlagsMore() {
        val s = SiftClassifier.Scores(explicit = 0.40f, suggestive = 0.05f)
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.RELAXED))
        assertEquals(SiftLabel.FINE, SiftClassifier.label(s, SiftSensitivity.BALANCED))
        assertEquals(SiftLabel.EXPLICIT, SiftClassifier.label(s, SiftSensitivity.STRICT))
    }

    @Test
    fun softmaxTurnsRawNumbersIntoShares() {
        val p = SiftClassifier.softmax(floatArrayOf(1f, 1f, 3f, 1f, 1f))
        assertEquals(1f, p.sum(), 1e-5f)
        assertEquals(2, p.indices.maxByOrNull { p[it] })
        val huge = SiftClassifier.softmax(floatArrayOf(1000f, -1000f, 0f, 0f, 0f))
        assertEquals(1f, huge[0], 1e-5f)
    }

    @Test
    fun scoresNeverPassOne() {
        val parts = SiftClassifier.parts(detections("ANUS_EXPOSED" to 0.99f))
        val s = SiftClassifier.combine(classes(porn = 0.6f, hentai = 0.3f, sexy = 0.1f), parts)
        assertTrue(s.explicit <= 1f && s.suggestive >= 0f && s.flagged <= 1f)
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
    fun longVideosGetMoreLooksThanShortOnes() {
        assertEquals(1, SiftClassifier.framePositions(2_000).size)
        assertEquals(3, SiftClassifier.framePositions(10_000).size)
        assertEquals(6, SiftClassifier.framePositions(120_000).size)
        assertTrue(SiftClassifier.framePositions(120_000).all { it in 0f..1f })
    }
}
