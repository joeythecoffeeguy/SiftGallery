package com.inferno.gallery.sift

/** What Sift thinks a photo or video is. */
enum class SiftLabel { FINE, SEXUAL, NUDITY, UNDERWEAR, INTIMATE, DRAWN }

/** How a classifier model answers, so its answer can be turned into a vote. */
enum class SiftVoteKind {
    /** drawings, hentai, neutral, porn, sexy */
    FIVE_CLASS,
    /** normal, nsfw */
    NSFW_SECOND,
    /** nsfw, normal */
    NSFW_FIRST,
    /** neutral, low, medium, high */
    FOUR_LEVELS
}

/** How sure Sift must be before it flags something. A lower bar flags more. */
enum class SiftSensitivity(val threshold: Float) {
    RELAXED(0.70f),
    BALANCED(0.50f),
    STRICT(0.35f)
}

/**
 * Turns the raw answers of Sift's models into one label.
 *
 * - A nudity detector (NudeNet 320n) finds exposed body parts. It is always used.
 * - Any number of adult-content classifiers each give a vote. Their votes are averaged, so one
 *   model that is wrong alone does not flag a photo when the others disagree.
 *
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

    /** One classifier's opinion: [hard] = adult for sure, [mild] = at least revealing. Both 0..1. */
    data class Vote(val hard: Float, val mild: Float)

    /** How strongly a picture belongs to each group, each 0..1. */
    data class Scores(
        val sexual: Float = 0f,
        val nudity: Float = 0f,
        val underwear: Float = 0f,
        val intimate: Float = 0f,
        val drawn: Float = 0f
    ) {
        fun of(label: SiftLabel): Float = when (label) {
            SiftLabel.SEXUAL -> sexual
            SiftLabel.NUDITY -> nudity
            SiftLabel.UNDERWEAR -> underwear
            SiftLabel.INTIMATE -> intimate
            SiftLabel.DRAWN -> drawn
            SiftLabel.FINE -> 0f
        }
    }

    /**
     * The detector can take a finger or an elbow for a private part. When classifiers are on
     * and none of them finds the picture even revealing, its find counts for less, so only a
     * very sure detection still flags the picture.
     */
    private const val UNBACKED_DETECTION_FACTOR = 0.55f
    private const val BACKING_NEEDED = 0.25f

    /** With no private part showing, classifiers must be this much surer to call it sexual. */
    private const val NO_PRIVATE_PART_FACTOR = 0.6f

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

    /** Turns one classifier's answer (shares that add up to 1) into a vote. */
    fun vote(kind: SiftVoteKind, p: FloatArray): Vote {
        fun at(i: Int) = p.getOrElse(i) { 0f }
        val vote = when (kind) {
            SiftVoteKind.FIVE_CLASS -> Vote(at(CLASS_PORN) + at(CLASS_HENTAI), at(CLASS_PORN) + at(CLASS_HENTAI) + at(CLASS_SEXY))
            SiftVoteKind.NSFW_SECOND -> Vote(at(1), at(1))
            SiftVoteKind.NSFW_FIRST -> Vote(at(0), at(0))
            SiftVoteKind.FOUR_LEVELS -> Vote(at(2) + at(3), at(1) + at(2) + at(3))
        }
        return Vote(vote.hard.coerceIn(0f, 1f), vote.mild.coerceIn(0f, 1f))
    }

    /**
     * Puts the detector and the classifiers together.
     *
     * - Nudity: the detector found an exposed private part. With classifiers on, they must at
     *   least find the picture revealing, or the detector must be very sure.
     * - Sexual: the classifiers agree it is adult, and the detector found bare skin.
     * - Underwear: the classifiers find it revealing, and there is bare skin but nothing private.
     * - Intimate: the classifiers flag it, but the detector sees nobody undressed (couples,
     *   kissing, a pose). In tests this is where a clothed wedding photo landed.
     * - Drawn: the five-class model says it is adult drawn art, or it is a drawing and the
     *   other signals flag it.
     *
     * [fiveClass] is the five-class model's answer when that model is in use, else null.
     */
    fun combine(parts: Parts, votes: List<Vote>, fiveClass: FloatArray?, otherVotes: List<Vote> = emptyList()): Scores {
        val hard = if (votes.isEmpty()) 0f else votes.sumOf { it.hard.toDouble() }.toFloat() / votes.size
        val mild = if (votes.isEmpty()) 0f else votes.sumOf { it.mild.toDouble() }.toFloat() / votes.size
        val sexual = hard * when {
            parts.nude > 0f -> 1f
            parts.bareSkin > 0f -> NO_PRIVATE_PART_FACTOR
            else -> 0f
        }
        val backed = votes.isEmpty() || mild >= BACKING_NEEDED
        val nudity = if (backed) parts.nude else parts.nude * UNBACKED_DETECTION_FACTOR
        var drawn = 0f
        if (fiveClass != null) {
            val hentai = fiveClass.getOrElse(CLASS_HENTAI) { 0f }
            val drawings = fiveClass.getOrElse(CLASS_DRAWINGS) { 0f }
            drawn = hentai
            if (hentai + drawings >= 0.5f) {
                val others = if (otherVotes.isEmpty()) 0f
                else otherVotes.sumOf { it.hard.toDouble() }.toFloat() / otherVotes.size
                drawn = maxOf(drawn, nudity, others)
            }
        }
        return Scores(
            sexual = sexual.coerceIn(0f, 1f),
            nudity = nudity.coerceIn(0f, 1f),
            underwear = if (parts.bareSkin > 0f) mild.coerceIn(0f, 1f) else 0f,
            intimate = if (parts.bareSkin > 0f) 0f else mild.coerceIn(0f, 1f),
            drawn = drawn.coerceIn(0f, 1f)
        )
    }

    /** Below this, the quick first look counts as "nothing here". */
    private const val QUICK_LOOK_BAR = 0.15f

    /**
     * Most photos are ordinary. The detector and the quickest classifier look at every picture;
     * the slower classifiers are only asked when those two see anything at all.
     */
    fun needsFullLook(parts: Parts, quick: Vote): Boolean =
        parts.nude > 0f || parts.bareSkin > 0f || quick.mild >= QUICK_LOOK_BAR

    /** A video is judged by its worst frame, group by group. */
    fun combineFrames(frames: List<Scores>): Scores {
        if (frames.isEmpty()) return Scores()
        return Scores(
            sexual = frames.maxOf { it.sexual },
            nudity = frames.maxOf { it.nudity },
            underwear = frames.maxOf { it.underwear },
            intimate = frames.maxOf { it.intimate },
            drawn = frames.maxOf { it.drawn }
        )
    }

    /** The first group, strongest kind first, that passes the bar. */
    fun label(scores: Scores, sensitivity: SiftSensitivity, includeIntimate: Boolean): SiftLabel {
        val t = sensitivity.threshold
        return when {
            scores.drawn >= t -> SiftLabel.DRAWN
            scores.sexual >= t -> SiftLabel.SEXUAL
            scores.nudity >= t -> SiftLabel.NUDITY
            scores.underwear >= t -> SiftLabel.UNDERWEAR
            includeIntimate && scores.intimate >= t -> SiftLabel.INTIMATE
            else -> SiftLabel.FINE
        }
    }

    /** Where in a video to look, as shares of its length. Short clips get fewer looks. */
    fun framePositions(durationMs: Long): List<Float> = when {
        durationMs <= 0L -> listOf(0f)
        durationMs < 3_000L -> listOf(0.5f)
        durationMs < 15_000L -> listOf(0.15f, 0.5f, 0.85f)
        else -> listOf(0.08f, 0.25f, 0.42f, 0.58f, 0.75f, 0.92f)
    }
}
