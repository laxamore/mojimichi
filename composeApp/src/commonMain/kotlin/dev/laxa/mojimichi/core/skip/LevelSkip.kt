package dev.laxa.mojimichi.core.skip

import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.path.LearningPath
import dev.laxa.mojimichi.core.srs.HOUR_MS
import kotlin.math.ceil
import kotlin.random.Random

/** Rules for level exams; every number here is a setting. */
data class ExamRules(
    val kanjiPassShare: Double = 0.9,
    val wordPassShare: Double = 0.9,
    val wordSampleShare: Double = 1.0 / 3,
    val minWords: Int = 10,
    val secondsPerQuestion: Int? = 30,
    val retryAfterMs: Long = 24 * HOUR_MS,
    val verificationsPerDay: Int = 40,
    /** A skipped level reopens when more than this share of its verifications fail. */
    val reopenShare: Double = 0.2,
)

/** The items asked in one level exam. */
data class LevelExam(val level: Int, val kanji: List<ItemKey>, val words: List<ItemKey>, val untestedWords: List<ItemKey>) {
    val items: List<ItemKey> get() = kanji + words
}

/** Per-item result of an exam: both meaning and reading must be right. */
data class ExamAnswer(val key: ItemKey, val correct: Boolean)

data class ExamResult(
    val level: Int,
    val kanjiScore: Double,
    val wordScore: Double,
    val passed: Boolean,
    val correct: List<ItemKey>,
    val wrong: List<ItemKey>,
)

object LevelExams {
    fun build(path: LearningPath, level: Int, rules: ExamRules, random: Random = Random.Default): LevelExam {
        val kanji = path.kanjiInLevel(level).map { it.key }
        val words = path.wordsInLevel(level).map { it.key }.shuffled(random)
        val sample = ceil(words.size * rules.wordSampleShare).toInt().coerceAtLeast(rules.minWords).coerceAtMost(words.size)
        return LevelExam(level, kanji.shuffled(random), words.take(sample), words.drop(sample))
    }

    fun score(exam: LevelExam, answers: List<ExamAnswer>, rules: ExamRules): ExamResult {
        val byKey = answers.associateBy { it.key }
        fun share(keys: List<ItemKey>) = if (keys.isEmpty()) 1.0 else keys.count { byKey[it]?.correct == true }.toDouble() / keys.size
        val kanjiScore = share(exam.kanji)
        val wordScore = share(exam.words)
        return ExamResult(
            level = exam.level,
            kanjiScore = kanjiScore,
            wordScore = wordScore,
            passed = kanjiScore >= rules.kanjiPassShare && wordScore >= rules.wordPassShare,
            correct = exam.items.filter { byKey[it]?.correct == true },
            wrong = exam.items.filter { byKey[it]?.correct != true },
        )
    }

    /** Whether a skipped level should reopen, given its verification results so far. */
    fun shouldReopen(verified: Int, failed: Int, rules: ExamRules): Boolean {
        val total = verified + failed
        return total >= 5 && failed.toDouble() / total > rules.reopenShare
    }
}

/**
 * Adaptive placement test: a binary search over levels. Each step tests a small sample from
 * one level; a pass moves the search up, a fail moves it down. It only suggests a level.
 */
class PlacementTest(private val path: LearningPath, private val random: Random = Random.Default) {
    private var low = 1
    private var high = path.levelCount
    var lastPassed: Int = 0
        private set

    val done: Boolean get() = low > high

    fun nextLevel(): Int? = if (done) null else (low + high) / 2

    /** 6 kanji and 4 words from [level]. */
    fun sample(level: Int): List<ItemKey> {
        val kanji = path.kanjiInLevel(level).map { it.key }.shuffled(random).take(6)
        val words = path.wordsInLevel(level).map { it.key }.shuffled(random).take(4)
        return kanji + words
    }

    /** Records the result for [level]: passed when at least 80% of the sample was right. */
    fun record(level: Int, correct: Int, total: Int) {
        if (total > 0 && correct.toDouble() / total >= 0.8) {
            lastPassed = maxOf(lastPassed, level)
            low = level + 1
        } else {
            high = level - 1
        }
    }

    /** The suggested starting level: one above the highest band passed. */
    fun estimatedLevel(): Int = (lastPassed + 1).coerceAtMost(path.levelCount)
}

/** Items in a skipped level that were never tested become verification cards. */
fun untestedItems(path: LearningPath, level: Int, tested: Set<ItemKey>): List<ItemKey> =
    path.level(level).filter { !it.extraTrack && it.type != ItemType.Component && it.key !in tested }.map { it.key }
