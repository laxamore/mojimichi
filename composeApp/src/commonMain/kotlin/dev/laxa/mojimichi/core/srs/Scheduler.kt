package dev.laxa.mojimichi.core.srs

import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Skill
import kotlin.math.abs
import kotlin.math.roundToLong

const val HOUR_MS = 3_600_000L
const val DAY_MS = 86_400_000L

enum class CardState(val id: String) {
    Lesson("lesson"),
    Learning("learning"),
    Review("review"),
    Relearning("relearning"),
    Verify("verify"),
    Suspended("suspended");

    companion object {
        fun of(id: String) = entries.first { it.id == id }
    }
}

/** A study card: one skill of one item, with its memory state. */
data class Card(
    val key: ItemKey,
    val skill: Skill,
    val level: Int?,
    val state: CardState,
    val stability: Double? = null,
    val difficulty: Double? = null,
    val due: Long? = null,
    val lastReview: Long? = null,
    val learningStep: Int = 0,
    val reps: Int = 0,
    val lapses: Int = 0,
    val leech: Boolean = false,
    val passed: Boolean = false,
    val unlockedAt: Long,
    val startedAt: Long? = null,
    val cachedText: String,
) {
    val type: ItemType get() = key.type

    /** Current interval in days, from the last review to the due date. */
    val intervalDays: Double?
        get() = if (due != null && lastReview != null) (due - lastReview).toDouble() / DAY_MS else null

    val stage: Stage
        get() = when (state) {
            CardState.Lesson -> Stage.Lesson
            CardState.Verify -> Stage.Seed
            CardState.Learning, CardState.Relearning -> Stage.Seed
            CardState.Suspended, CardState.Review ->
                Stage.forInterval(intervalDays ?: 0.0).let { if (passed && it == Stage.Seed) Stage.Sprout else it }
        }
}

/**
 * Display stages, derived from the interval: a card grows from a seed into a forest. Sprout is the
 * "passed" mark that unlocks later items: a card reaches it when it finishes its learning steps
 * (or proves itself in an exam), even if its first interval is under a week.
 */
enum class Stage {
    Lesson, Seed, Sprout, Bloom, Tree, Forest;

    companion object {
        fun forInterval(days: Double): Stage = when {
            days < 7 -> Seed
            days < 30 -> Sprout
            days < 120 -> Bloom
            days < 365 -> Tree
            else -> Forest
        }
    }
}

data class SchedulerConfig(
    /**
     * About 3.5 days from lesson to passing when every answer is right. 23 and 47 hours rather
     * than whole days, so a review done at the same time each day is already due.
     */
    val learningStepsMs: List<Long> = listOf(4 * HOUR_MS, 8 * HOUR_MS, 23 * HOUR_MS, 47 * HOUR_MS),
    /** The first levels go faster (about 1.5 days to pass) so a new learner gets going quickly. */
    val fastLevels: Int = 2,
    val fastLearningStepsMs: List<Long> = listOf(2 * HOUR_MS, 4 * HOUR_MS, 8 * HOUR_MS, 23 * HOUR_MS),
    val relearningStepsMs: List<Long> = listOf(8 * HOUR_MS),
    val leechLapses: Int = 6,
)

/** The outcome of answering a card: its new state and what to log. */
data class ReviewOutcome(val card: Card, val grade: Grade, val elapsedDays: Double, val scheduledDays: Double)

/**
 * Applies FSRS plus the app's study rules (learning steps, relearning, leeches, unlocking)
 * to cards. Pure: callers persist the returned cards.
 */
class Scheduler(
    private val fsrs: Fsrs = Fsrs(),
    private val config: SchedulerConfig = SchedulerConfig(),
) {
    /** A finished lesson counts as the first (Good) answer; the card starts its learning steps. */
    fun completeLesson(card: Card, now: Long): ReviewOutcome {
        val next = card.copy(
            state = CardState.Learning,
            stability = fsrs.initialStability(Grade.Good),
            difficulty = fsrs.initialDifficulty(Grade.Good),
            learningStep = 0,
            lastReview = now,
            due = now + learningSteps(card).first(),
            reps = 1,
            startedAt = card.startedAt ?: now,
        )
        return ReviewOutcome(next, Grade.Good, 0.0, 0.0)
    }

    fun answer(card: Card, grade: Grade, now: Long): ReviewOutcome {
        require(card.state in listOf(CardState.Learning, CardState.Relearning, CardState.Review)) {
            "cannot review a card in state ${card.state}"
        }
        val s = card.stability ?: fsrs.initialStability(grade)
        val d = card.difficulty ?: fsrs.initialDifficulty(grade)
        val elapsed = card.lastReview?.let { (now - it).toDouble() / DAY_MS } ?: 0.0
        val scheduled = card.intervalDays ?: 0.0
        val newD = fsrs.nextDifficulty(d, grade)

        val next = when (card.state) {
            CardState.Learning, CardState.Relearning -> {
                val steps = if (card.state == CardState.Learning) learningSteps(card) else config.relearningStepsMs
                // Steps of a day or more are real recall, not same-day repetition.
                val newS = if (elapsed >= 1.0) fsrs.recallStability(d, s, fsrs.retrievability(elapsed, s), grade) else fsrs.shortTermStability(s, grade)
                if (grade == Grade.Again) {
                    // A miss goes back one step, not to the start, so a late slip doesn't cost days.
                    val back = (card.learningStep - 1).coerceAtLeast(0)
                    card.copy(stability = fsrs.shortTermStability(s, grade), difficulty = newD, learningStep = back, due = now + steps[back])
                } else if (card.learningStep + 1 < steps.size) {
                    card.copy(stability = newS, difficulty = newD, learningStep = card.learningStep + 1, due = now + steps[card.learningStep + 1])
                } else {
                    graduate(card.copy(stability = newS, difficulty = newD), now)
                }
            }
            else -> {
                if (elapsed < 1.0) {
                    // Reviewed again on the same day (e.g. extra study before it was due).
                    val newS = fsrs.shortTermStability(s, grade)
                    if (grade == Grade.Again) lapse(card, newS, newD, now) else schedule(card.copy(stability = newS, difficulty = newD), now)
                } else {
                    val r = fsrs.retrievability(elapsed, s)
                    if (grade == Grade.Again) {
                        lapse(card, fsrs.forgetStability(d, s, r), newD, now)
                    } else {
                        schedule(card.copy(stability = fsrs.recallStability(d, s, r, grade), difficulty = newD), now)
                    }
                }
            }
        }.let { it.copy(reps = card.reps + 1, lastReview = now) }

        return ReviewOutcome(markPassed(next), grade, elapsed, scheduled)
    }

    /**
     * An item answered correctly in a level exam, a verification review or an item check:
     * it becomes a review card whose next review comes within a few days, and counts as
     * passed for unlocking.
     */
    fun proven(card: Card, now: Long): ReviewOutcome {
        val s = fsrs.initialStability(Grade.Good)
        val next = schedule(
            card.copy(
                state = CardState.Review,
                stability = s,
                difficulty = fsrs.initialDifficulty(Grade.Good),
                reps = card.reps + 1,
                startedAt = card.startedAt ?: now,
                lastReview = now,
            ),
            now,
        ).copy(passed = true)
        return ReviewOutcome(next, Grade.Good, 0.0, 0.0)
    }

    /** An item failed in an exam or verification: it goes to lessons like any new item. */
    fun failedProof(card: Card): Card =
        card.copy(state = CardState.Lesson, due = null, stability = null, difficulty = null, learningStep = 0)

    private fun learningSteps(card: Card): List<Long> =
        if ((card.level ?: Int.MAX_VALUE) <= config.fastLevels) config.fastLearningStepsMs else config.learningStepsMs

    private fun graduate(card: Card, now: Long): Card = schedule(card, now)

    private fun schedule(card: Card, now: Long): Card {
        val days = fuzz(fsrs.intervalDays(card.stability!!), card.key)
        return card.copy(state = CardState.Review, learningStep = 0, due = now + (days * DAY_MS).roundToLong())
    }

    private fun lapse(card: Card, s: Double, d: Double, now: Long): Card {
        val lapses = card.lapses + 1
        return card.copy(
            state = CardState.Relearning,
            stability = s,
            difficulty = d,
            learningStep = 0,
            lapses = lapses,
            leech = card.leech || lapses >= config.leechLapses,
            due = now + config.relearningStepsMs.first(),
        )
    }

    /** A card passes when it graduates from its learning steps; passing is never taken back. */
    private fun markPassed(card: Card): Card =
        if (!card.passed && card.state == CardState.Review) card.copy(passed = true) else card

    /** Spreads reviews by up to ±5% (deterministic per item) so items learned together don't stay together. */
    private fun fuzz(days: Double, key: ItemKey): Double {
        if (days < 3) return days
        val unit = (abs(key.raw.hashCode() % 1000) / 1000.0) * 2 - 1
        return days * (1 + 0.05 * unit)
    }
}
