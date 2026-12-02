package dev.laxa.mojimichi.core.srs

import kotlin.math.exp
import kotlin.math.pow

/**
 * FSRS-5 (Free Spaced Repetition Scheduler) memory model.
 *
 * Each card has a stability S (days until recall probability drops to 90%) and a difficulty
 * D (1..10). Reviews update both; the next interval is the time at which predicted recall
 * falls to [desiredRetention]. Formulas follow the published algorithm
 * (https://github.com/open-spaced-repetition/fsrs4anki/wiki/The-Algorithm).
 */
class Fsrs(
    private val w: DoubleArray = DEFAULT_WEIGHTS,
    val desiredRetention: Double = 0.9,
    private val maximumIntervalDays: Double = 36_500.0,
) {
    init {
        require(w.size == 19) { "FSRS-5 needs 19 weights" }
        require(desiredRetention in 0.7..0.99) { "desired retention out of range" }
    }

    fun retrievability(elapsedDays: Double, stability: Double): Double =
        (1.0 + FACTOR * elapsedDays.coerceAtLeast(0.0) / stability).pow(DECAY)

    /** Days until recall probability reaches [desiredRetention]. */
    fun intervalDays(stability: Double): Double =
        (stability / FACTOR * (desiredRetention.pow(1.0 / DECAY) - 1.0)).coerceIn(1.0, maximumIntervalDays)

    fun initialStability(grade: Grade): Double = w[grade.value - 1].coerceAtLeast(0.1)

    fun initialDifficulty(grade: Grade): Double = (w[4] - exp(w[5] * (grade.value - 1)) + 1.0).coerceIn(1.0, 10.0)

    fun nextDifficulty(d: Double, grade: Grade): Double {
        val delta = -w[6] * (grade.value - 3)
        val damped = d + delta * (10.0 - d) / 9.0
        val reverted = w[7] * initialDifficulty(Grade.Easy) + (1 - w[7]) * damped
        return reverted.coerceIn(1.0, 10.0)
    }

    /** Stability after a successful long-term review (grade Hard, Good or Easy). */
    fun recallStability(d: Double, s: Double, r: Double, grade: Grade): Double {
        val hardPenalty = if (grade == Grade.Hard) w[15] else 1.0
        val easyBonus = if (grade == Grade.Easy) w[16] else 1.0
        return s * (exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp(w[10] * (1 - r)) - 1) * hardPenalty * easyBonus + 1)
    }

    /** Stability after forgetting (grade Again) in a long-term review. */
    fun forgetStability(d: Double, s: Double, r: Double): Double {
        val next = w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp(w[14] * (1 - r))
        return minOf(next, s / exp(w[17] * w[18])).coerceAtLeast(0.1)
    }

    /** Stability after a review on the same day (learning steps). */
    fun shortTermStability(s: Double, grade: Grade): Double =
        (s * exp(w[17] * (grade.value - 3 + w[18]))).coerceAtLeast(0.1)

    companion object {
        const val DECAY = -0.5
        const val FACTOR = 19.0 / 81.0

        /** Published FSRS-5 default parameters. */
        val DEFAULT_WEIGHTS = doubleArrayOf(
            0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192,
            1.01925, 1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621,
        )
    }
}

enum class Grade(val value: Int) {
    Again(1), Hard(2), Good(3), Easy(4);

    companion object {
        fun of(value: Int) = entries.first { it.value == value }
    }
}
