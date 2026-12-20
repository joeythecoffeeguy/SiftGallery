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

    private fun five(drawings: Float = 0f, hentai: Float = 0f, neutral: Float = 0f, porn: Float = 0f, sexy: Float = 0f) =
        floatArrayOf(drawings, hentai, neutral, porn, sexy)

    private fun fiveVote(shares: FloatArray) = SiftClassifier.vote(SiftVoteKind.FIVE_CLASS, shares)
    private fun binary(nsfw: Float) = SiftClassifier.Vote(nsfw, nsfw)

    private val nothingSeen = SiftClassifier.Parts(0f, 0f)
    private val balanced = SiftSensitivity.BALANCED

    private fun label(s: SiftClassifier.Scores, couples: Boolean = false, how: SiftSensitivity = balanced) =
        SiftClassifier.label(s, how, couples)

    @Test
    fun detectorLabelsMatchTheModel() {
        assertEquals(18, SiftClassifier.DETECTOR_LABELS.size)
        assertEquals(3, SiftClassifier.DETECTOR_LABELS.indexOf("FEMALE_BREAST_EXPOSED"))
        assertEquals(14, SiftClassifier.DETECTOR_LABELS.indexOf("MALE_GENITALIA_EXPOSED"))
        assertEquals(5, SiftClassifier.CLASS_COUNT)
    }

    @Test
    fun votesAreReadInEachModelsOwnOrder() {
        val fiveClass = fiveVote(five(porn = 0.6f, hentai = 0.1f, sexy = 0.2f, neutral = 0.1f))
        assertEquals(0.7f, fiveClass.hard, 1e-5f)
        assertEquals(0.9f, fiveClass.mild, 1e-5f)
        assertEquals(binary(0.8f), SiftClassifier.vote(SiftVoteKind.NSFW_SECOND, floatArrayOf(0.2f, 0.8f)))
        assertEquals(binary(0.8f), SiftClassifier.vote(SiftVoteKind.NSFW_FIRST, floatArrayOf(0.8f, 0.2f)))
        val levels = SiftClassifier.vote(SiftVoteKind.FOUR_LEVELS, floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f))
        assertEquals(0.7f, levels.hard, 1e-5f)
        assertEquals(0.9f, levels.mild, 1e-5f)
    }

    @Test
    fun nudePartWithNoClassifierIsNudity() {
        // Measured on a nude statue: detector 0.62. Works with the built-in detector alone.
        val parts = SiftClassifier.parts(detections("FEMALE_BREAST_EXPOSED" to 0.62f, "BELLY_EXPOSED" to 0.72f))
        val s = SiftClassifier.combine(parts, emptyList(), null)
        assertEquals(0.62f, s.nudity, 1e-6f)
        assertEquals(SiftLabel.NUDITY, label(s))
        assertEquals(SiftLabel.FINE, label(s, how = SiftSensitivity.RELAXED))
    }

    @Test
    fun nudityThatTheClassifiersCallAdultIsSexual() {
        val parts = SiftClassifier.parts(detections("FEMALE_GENITALIA_EXPOSED" to 0.8f))
        val porn = five(porn = 0.95f, neutral = 0.05f)
        val s = SiftClassifier.combine(parts, listOf(fiveVote(porn), binary(0.9f)), porn, listOf(binary(0.9f)))
        assertEquals(SiftLabel.SEXUAL, label(s))
    }

    @Test
    fun nudityThatTheClassifiersOnlyFindRevealingStaysNudity() {
        val parts = SiftClassifier.parts(detections("BUTTOCKS_EXPOSED" to 0.7f))
        val calm = five(neutral = 0.6f, sexy = 0.4f)
        val s = SiftClassifier.combine(parts, listOf(fiveVote(calm), binary(0.2f)), calm, listOf(binary(0.2f)))
        assertEquals(SiftLabel.NUDITY, label(s))
    }

    @Test
    fun aDetectionTheClassifiersDoNotBackIsNotNudity() {
        // Seen on a phone: a raised finger in a selfie was taken for a private part.
        val parts = SiftClassifier.parts(detections("MALE_GENITALIA_EXPOSED" to 0.8f))
        val calm = five(neutral = 0.97f, sexy = 0.03f)
        val s = SiftClassifier.combine(parts, listOf(fiveVote(calm), binary(0.02f)), calm, listOf(binary(0.02f)))
        assertEquals(SiftLabel.FINE, label(s))
        // With no classifier on there is nobody to ask, so the detector's word stands.
        assertEquals(SiftLabel.NUDITY, label(SiftClassifier.combine(parts, emptyList(), null)))
        // A very sure detection still counts by itself.
        val sure = SiftClassifier.parts(detections("MALE_GENITALIA_EXPOSED" to 0.95f))
        assertEquals(SiftLabel.NUDITY, label(SiftClassifier.combine(sure, listOf(fiveVote(calm)), calm)))
    }

    @Test
    fun weakStrayDetectionIsIgnored() {
        // Measured on an ordinary photo: a stray 0.23 hit.
        val parts = SiftClassifier.parts(detections("FEMALE_GENITALIA_EXPOSED" to 0.23f))
        assertEquals(nothingSeen, parts)
        assertEquals(SiftLabel.FINE, label(SiftClassifier.combine(parts, emptyList(), null), how = SiftSensitivity.STRICT))
    }

    @Test
    fun coveredPartsAndFacesAreNotNudity() {
        val parts = SiftClassifier.parts(
            detections("FEMALE_BREAST_COVERED" to 0.9f, "BUTTOCKS_COVERED" to 0.8f, "FACE_FEMALE" to 0.95f, "FEET_EXPOSED" to 0.9f)
        )
        assertEquals(nothingSeen, parts)
    }

    @Test
    fun adultWithBareSkinButNoPrivatePartNeedsSurerClassifiers() {
        val parts = SiftClassifier.parts(detections("BELLY_EXPOSED" to 0.6f))
        val sure = SiftClassifier.combine(parts, listOf(binary(0.95f)), null)
        assertEquals(SiftLabel.SEXUAL, label(sure))
        val unsure = SiftClassifier.combine(parts, listOf(binary(0.7f)), null)
        assertEquals(SiftLabel.UNDERWEAR, label(unsure))
    }

    @Test
    fun revealingWithBareSkinIsUnderwear() {
        val parts = SiftClassifier.parts(detections("BELLY_EXPOSED" to 0.7f))
        val sexy = five(sexy = 0.8f, neutral = 0.2f)
        val s = SiftClassifier.combine(parts, listOf(fiveVote(sexy)), sexy)
        assertEquals(SiftLabel.UNDERWEAR, label(s))
    }

    @Test
    fun clothedCoupleIsLeftAloneUnlessCouplesIsOn() {
        // Measured on a clothed wedding couple: the five-class model said porn 1.00, detector saw nothing.
        val porn = five(porn = 1f)
        val s = SiftClassifier.combine(nothingSeen, listOf(fiveVote(porn)), porn)
        assertEquals(0f, s.sexual, 1e-6f)
        assertEquals(SiftLabel.FINE, label(s))
        assertEquals(SiftLabel.INTIMATE, label(s, couples = true))
    }

    @Test
    fun oneModelAloneDoesNotFlagWhenTheOthersDisagree() {
        // The same wedding photo with four more models on: they all said normal.
        val porn = five(porn = 1f)
        val others = listOf(binary(0.01f), binary(0.02f), binary(0.01f), binary(0.03f))
        val s = SiftClassifier.combine(nothingSeen, listOf(fiveVote(porn)) + others, porn, others)
        assertEquals(SiftLabel.FINE, label(s, couples = true))
        assertEquals(SiftLabel.FINE, label(s, couples = true, how = SiftSensitivity.STRICT))
    }

    @Test
    fun slowModelsAreOnlyAskedWhenTheQuickLookSeesSomething() {
        assertEquals(false, SiftClassifier.needsFullLook(nothingSeen, binary(0.02f)))
        assertEquals(true, SiftClassifier.needsFullLook(nothingSeen, binary(0.2f)))
        assertEquals(true, SiftClassifier.needsFullLook(SiftClassifier.Parts(0f, 0.4f), binary(0f)))
        assertEquals(true, SiftClassifier.needsFullLook(SiftClassifier.Parts(0.3f, 0.3f), binary(0f)))
        assertEquals(SiftModel.entries.toSet(), SiftModels.QUICKEST_FIRST.toSet())
    }

    @Test
    fun adultDrawnArtIsDrawn() {
        val hentai = five(hentai = 0.9f, drawings = 0.1f)
        val s = SiftClassifier.combine(nothingSeen, listOf(fiveVote(hentai)), hentai)
        assertEquals(SiftLabel.DRAWN, label(s))
    }

    @Test
    fun aDrawingWithClearNudityIsDrawnNotNudity() {
        val parts = SiftClassifier.parts(detections("FEMALE_BREAST_EXPOSED" to 0.95f))
        val drawing = five(drawings = 0.9f, neutral = 0.1f)
        val s = SiftClassifier.combine(parts, listOf(fiveVote(drawing)), drawing)
        assertEquals(SiftLabel.DRAWN, label(s))
    }

    @Test
    fun harmlessDrawingsAndOrdinaryPhotosAreFine() {
        val drawing = five(drawings = 1f)
        assertEquals(SiftLabel.FINE, label(SiftClassifier.combine(nothingSeen, listOf(fiveVote(drawing)), drawing), couples = true, how = SiftSensitivity.STRICT))
        val photo = five(neutral = 1f)
        assertEquals(SiftLabel.FINE, label(SiftClassifier.combine(nothingSeen, listOf(fiveVote(photo), binary(0f)), photo, listOf(binary(0f))), couples = true, how = SiftSensitivity.STRICT))
    }

    @Test
    fun withoutTheFiveClassModelNothingIsCalledDrawn() {
        val s = SiftClassifier.combine(nothingSeen, listOf(binary(0.9f)), null)
        assertEquals(0f, s.drawn, 1e-6f)
    }

    @Test
    fun stricterSettingFlagsMore() {
        val s = SiftClassifier.Scores(nudity = 0.40f)
        assertEquals(SiftLabel.FINE, label(s, how = SiftSensitivity.RELAXED))
        assertEquals(SiftLabel.FINE, label(s))
        assertEquals(SiftLabel.NUDITY, label(s, how = SiftSensitivity.STRICT))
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
    fun videoIsJudgedByItsWorstFrame() {
        val frames = listOf(
            SiftClassifier.Scores(sexual = 0.02f, underwear = 0.03f),
            SiftClassifier.Scores(sexual = 0.85f, nudity = 0.6f),
            SiftClassifier.Scores(underwear = 0.60f)
        )
        val s = SiftClassifier.combineFrames(frames)
        assertEquals(0.85f, s.sexual, 1e-6f)
        assertEquals(0.60f, s.underwear, 1e-6f)
        assertEquals(SiftLabel.SEXUAL, label(s))
        assertEquals(SiftClassifier.Scores(), SiftClassifier.combineFrames(emptyList()))
    }

    @Test
    fun longVideosGetMoreLooksThanShortOnes() {
        assertEquals(1, SiftClassifier.framePositions(2_000).size)
        assertEquals(3, SiftClassifier.framePositions(10_000).size)
        assertEquals(6, SiftClassifier.framePositions(120_000).size)
        assertTrue(SiftClassifier.framePositions(120_000).all { it in 0f..1f })
    }

    @Test
    fun everyModelHasItsOwnFileAndAChecksum() {
        val models = SiftModel.entries
        assertEquals(models.size, models.map { it.fileName }.toSet().size)
        assertEquals(models.size, models.map { it.id }.toSet().size)
        assertTrue(models.all { it.sha256.length == 64 && it.url.startsWith("https://huggingface.co/") && it.bytes > 1_000_000 })
        assertEquals("nudenet+five+falcon", SiftModels.signature(listOf(SiftModel.FIVE_CLASS, SiftModel.FALCONSAI)))
    }
}
