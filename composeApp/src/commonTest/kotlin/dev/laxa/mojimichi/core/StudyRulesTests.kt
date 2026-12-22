package dev.laxa.mojimichi.core

import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.QuestionKind
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.answer.MeaningAnswers
import dev.laxa.mojimichi.core.answer.ReadingAnswers
import dev.laxa.mojimichi.core.answer.Verdict
import dev.laxa.mojimichi.core.path.LearningPath
import dev.laxa.mojimichi.core.path.PathItem
import dev.laxa.mojimichi.core.path.ProgressSnapshot
import dev.laxa.mojimichi.core.path.Progression
import dev.laxa.mojimichi.core.session.Prompt
import dev.laxa.mojimichi.core.session.ReviewSession
import dev.laxa.mojimichi.core.session.SessionMode
import dev.laxa.mojimichi.core.skip.ExamAnswer
import dev.laxa.mojimichi.core.skip.ExamRules
import dev.laxa.mojimichi.core.skip.LevelExams
import dev.laxa.mojimichi.core.skip.PlacementTest
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.core.srs.Fsrs
import dev.laxa.mojimichi.core.srs.Grade
import dev.laxa.mojimichi.core.srs.HOUR_MS
import dev.laxa.mojimichi.core.srs.Scheduler
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.core.stroke.Pt
import dev.laxa.mojimichi.core.stroke.ReferenceStroke
import dev.laxa.mojimichi.core.stroke.StrokeMatcher
import dev.laxa.mojimichi.core.stroke.StrokeResult
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FsrsTest {
    private val fsrs = Fsrs()

    @Test fun retrievabilityAtStabilityIsTarget() {
        // By definition, recall probability is 90% after `stability` days.
        assertEquals(0.9, fsrs.retrievability(10.0, 10.0), 1e-3)
    }

    @Test fun intervalEqualsStabilityAtDefaultRetention() { assertEquals(10.0, fsrs.intervalDays(10.0), 1e-6) }

    @Test fun higherRetentionMeansShorterIntervals() {
        assertTrue(Fsrs(desiredRetention = 0.95).intervalDays(10.0) < Fsrs(desiredRetention = 0.85).intervalDays(10.0))
    }

    @Test fun initialStabilityGrowsWithGrade() {
        val s = Grade.entries.map { fsrs.initialStability(it) }
        assertEquals(s.sorted(), s)
    }

    @Test fun successGrowsStabilityAndFailureShrinksIt() {
        val d = fsrs.initialDifficulty(Grade.Good)
        val s = 10.0
        val r = fsrs.retrievability(10.0, s)
        assertTrue(fsrs.recallStability(d, s, r, Grade.Good) > s)
        assertTrue(fsrs.recallStability(d, s, r, Grade.Easy) > fsrs.recallStability(d, s, r, Grade.Good))
        assertTrue(fsrs.forgetStability(d, s, r) < s)
    }

    @Test fun difficultyStaysInRange() {
        var d = fsrs.initialDifficulty(Grade.Good)
        repeat(50) { d = fsrs.nextDifficulty(d, Grade.Again) }
        assertTrue(d <= 10.0)
        repeat(50) { d = fsrs.nextDifficulty(d, Grade.Easy) }
        assertTrue(d >= 1.0)
    }
}

class SchedulerTest {
    private val scheduler = Scheduler()
    private val t0 = 1_700_000_000_000L
    private fun lesson(key: String = "k:生", level: Int = 3) = Card(ItemKey(key), Skill.Recognition, level, CardState.Lesson, unlockedAt = t0, cachedText = "生")

    @Test fun lessonStartsLearningSteps() {
        val c = scheduler.completeLesson(lesson(), t0).card
        assertEquals(CardState.Learning, c.state)
        assertEquals(t0 + 4 * HOUR_MS, c.due)
    }

    @Test fun learningStepsThenGraduation() {
        var c = scheduler.completeLesson(lesson(), t0).card
        c = scheduler.answer(c, Grade.Good, t0 + 4 * HOUR_MS).card
        assertEquals(CardState.Learning, c.state)
        assertEquals(t0 + 12 * HOUR_MS, c.due)
        c = scheduler.answer(c, Grade.Good, t0 + 12 * HOUR_MS).card
        assertEquals(t0 + 35 * HOUR_MS, c.due)
        c = scheduler.answer(c, Grade.Good, t0 + 35 * HOUR_MS).card
        assertEquals(t0 + 82 * HOUR_MS, c.due)
        assertFalse(c.passed)
        c = scheduler.answer(c, Grade.Good, t0 + 82 * HOUR_MS).card
        assertEquals(CardState.Review, c.state)
        assertTrue(c.passed)
        assertEquals(Stage.Sprout, c.stage)
    }

    @Test fun firstLevelsPassFaster() {
        var c = scheduler.completeLesson(lesson(level = 2), t0).card
        assertEquals(t0 + 2 * HOUR_MS, c.due)
        for (step in listOf(2, 6, 14, 37)) {
            assertFalse(c.passed)
            c = scheduler.answer(c, Grade.Good, t0 + step * HOUR_MS).card
        }
        assertTrue(c.passed)
    }

    @Test fun lateMistakeInLearningGoesBackOneStep() {
        var c = scheduler.completeLesson(lesson(), t0).card
        c = scheduler.answer(c, Grade.Good, t0 + 4 * HOUR_MS).card
        c = scheduler.answer(c, Grade.Good, t0 + 12 * HOUR_MS).card
        c = scheduler.answer(c, Grade.Good, t0 + 35 * HOUR_MS).card
        c = scheduler.answer(c, Grade.Again, t0 + 82 * HOUR_MS).card
        assertEquals(2, c.learningStep)
        assertEquals(t0 + 82 * HOUR_MS + 23 * HOUR_MS, c.due)
    }

    @Test fun mistakeInLearningRestartsSteps() {
        var c = scheduler.completeLesson(lesson(), t0).card
        c = scheduler.answer(c, Grade.Good, t0 + 4 * HOUR_MS).card
        c = scheduler.answer(c, Grade.Again, t0 + 12 * HOUR_MS).card
        assertEquals(0, c.learningStep)
        assertEquals(t0 + 16 * HOUR_MS, c.due)
    }

    @Test fun reachesGuruAndPassesAfterSuccessfulReviews() {
        var c = scheduler.completeLesson(lesson(), t0).card
        var now = t0
        repeat(6) {
            now = c.due!!
            c = scheduler.answer(c, Grade.Good, now).card
        }
        assertTrue(c.passed)
        assertTrue(c.stage >= Stage.Sprout)
    }

    @Test fun lapseGoesToRelearningAndCountsLapses() {
        var c = scheduler.proven(lesson(), t0).card
        c = scheduler.answer(c, Grade.Again, c.due!!).card
        assertEquals(CardState.Relearning, c.state)
        assertEquals(1, c.lapses)
    }

    @Test fun leechAfterRepeatedLapses() {
        var c = scheduler.proven(lesson(), t0).card
        repeat(6) {
            c = scheduler.answer(c, Grade.Again, c.due!!).card // lapse
            c = scheduler.answer(c, Grade.Good, c.due!!).card // relearn
        }
        assertTrue(c.leech)
    }

    @Test fun provenItemsPassAndReturnWithinDays() {
        val c = scheduler.proven(lesson(), t0).card
        assertTrue(c.passed)
        assertEquals(CardState.Review, c.state)
        assertTrue(c.due!! - t0 in DAY_MS..7 * DAY_MS)
    }

    @Test fun passedIsSticky() {
        var c = scheduler.proven(lesson(), t0).card
        c = scheduler.answer(c, Grade.Again, c.due!!).card
        assertTrue(c.passed)
    }
}

class ProgressionTest {
    private fun path(): LearningPath {
        val items = listOf(
            PathItem(1, 1, ItemKey("c:口"), false),
            PathItem(2, 1, ItemKey("k:口"), false),
            PathItem(3, 1, ItemKey("k:日"), false),
            PathItem(4, 1, ItemKey("w:1:日本"), false),
            PathItem(5, 2, ItemKey("k:本"), false),
            PathItem(6, 2, ItemKey("w:2:本日"), true),
        )
        val prereqs = mapOf(
            ItemKey("k:口") to listOf(ItemKey("c:口")),
            ItemKey("w:1:日本") to listOf(ItemKey("k:日"), ItemKey("k:本")),
            ItemKey("w:2:本日") to listOf(ItemKey("k:日"), ItemKey("k:本")),
        )
        return LearningPath(items, prereqs)
    }

    @Test fun startUnlocksItemsWithoutPrerequisites() {
        val unlocked = Progression(path()).newlyUnlocked(ProgressSnapshot(1, emptySet(), emptySet(), false)).map { it.key.raw }
        assertEquals(listOf("c:口", "k:日"), unlocked)
    }

    @Test fun passingComponentUnlocksKanji() {
        val p = ProgressSnapshot(1, setOf(ItemKey("c:口"), ItemKey("k:日")), setOf(ItemKey("c:口")), false)
        assertEquals(listOf("k:口"), Progression(path()).newlyUnlocked(p).map { it.key.raw })
    }

    @Test fun wordWaitsForAllKanjiAndItsLevel() {
        val passed = setOf(ItemKey("k:日"), ItemKey("k:本"))
        val p = ProgressSnapshot(1, passed, passed, false)
        assertFalse(Progression(path()).newlyUnlocked(p).any { it.key.raw == "w:1:日本" && it.level > 1 })
    }

    @Test fun levelUpAtNinetyPercentOfKanji() {
        val prog = Progression(path())
        assertEquals(1, prog.levelAfterLevelUps(1, setOf(ItemKey("k:口")), emptySet()))
        assertEquals(2, prog.levelAfterLevelUps(1, setOf(ItemKey("k:口"), ItemKey("k:日")), emptySet()))
    }

    @Test fun withoutComponentsKanjiUnlockAtOnce() {
        val p = ProgressSnapshot(1, emptySet(), emptySet(), false, learnComponents = false)
        assertEquals(listOf("k:口", "k:日"), Progression(path()).newlyUnlocked(p).map { it.key.raw })
    }

    @Test fun skippedLevelsAreJumped() { assertEquals(2, Progression(path()).levelAfterLevelUps(1, emptySet(), setOf(1))) }

    @Test fun extraTrackOnlyWhenEnabled() {
        val passed = setOf(ItemKey("k:日"), ItemKey("k:本"))
        val unlocked = passed
        assertFalse(Progression(path()).newlyUnlocked(ProgressSnapshot(2, unlocked, passed, false)).any { it.extraTrack })
        assertTrue(Progression(path()).newlyUnlocked(ProgressSnapshot(2, unlocked, passed, true)).any { it.extraTrack })
    }
}

class LevelSkipTest {
    private val path = LearningPath(
        (1..10).map { PathItem(it, 1, ItemKey("k:$it"), false) } + (11..40).map { PathItem(it, 1, ItemKey("w:$it:語$it"), false) },
        emptyMap(),
    )
    private val rules = ExamRules()

    @Test fun examAsksAllKanjiAndAThirdOfWords() {
        val exam = LevelExams.build(path, 1, rules, Random(1))
        assertEquals(10, exam.kanji.size)
        assertEquals(10, exam.words.size)
        assertEquals(20, exam.untestedWords.size)
    }

    @Test fun passNeedsBothShares() {
        val exam = LevelExams.build(path, 1, rules, Random(1))
        val allRight = exam.items.map { ExamAnswer(it, true) }
        assertTrue(LevelExams.score(exam, allRight, rules).passed)
        val twoKanjiWrong = exam.items.map { ExamAnswer(it, it !in exam.kanji.take(2)) }
        assertFalse(LevelExams.score(exam, twoKanjiWrong, rules).passed)
    }

    @Test fun wrongItemsReportedEvenWhenPassed() {
        val exam = LevelExams.build(path, 1, rules, Random(1))
        val oneWordWrong = exam.items.map { ExamAnswer(it, it != exam.words.first()) }
        val r = LevelExams.score(exam, oneWordWrong, rules)
        assertTrue(r.passed)
        assertEquals(listOf(exam.words.first()), r.wrong)
    }

    @Test fun reopenThreshold() {
        assertFalse(LevelExams.shouldReopen(verified = 9, failed = 1, rules = rules))
        assertTrue(LevelExams.shouldReopen(verified = 7, failed = 3, rules = rules))
        assertFalse(LevelExams.shouldReopen(verified = 1, failed = 1, rules = rules))
    }

    @Test fun placementConvergesOnKnownLevel() {
        val big = LearningPath((1..60).map { PathItem(it, it, ItemKey("k:$it"), false) }, emptyMap())
        val test = PlacementTest(big, Random(2))
        val known = 23
        while (!test.done) {
            val level = test.nextLevel()!!
            test.record(level, if (level <= known) 10 else 0, 10)
        }
        assertEquals(known + 1, test.estimatedLevel())
    }
}

class ReviewSessionTest {
    private val key = ItemKey("k:生")
    private val prompt = Prompt(key, MeaningAnswers(listOf("life")), ReadingAnswers(listOf("せい"), listOf("しょう")))

    private fun answerCurrent(s: ReviewSession, meaning: String, reading: String) =
        s.answer(if (s.current!!.kind == QuestionKind.Meaning) meaning else reading)

    @Test fun reviewFinishesAfterBothPartsCorrect() {
        val s = ReviewSession(listOf(prompt), SessionMode.Review, Random(1), now = { 0L })
        answerCurrent(s, "life", "せい")
        assertFalse(s.isDone)
        answerCurrent(s, "life", "せい")
        assertTrue(s.isDone)
        assertTrue(s.firstTryCorrect(key))
    }

    @Test fun wrongAnswerIsAskedAgainAndRemembered() {
        val s = ReviewSession(listOf(prompt), SessionMode.Review, Random(1), now = { 0L })
        answerCurrent(s, "death", "がく")
        while (!s.isDone) answerCurrent(s, "life", "せい")
        assertFalse(s.firstTryCorrect(key))
    }

    @Test fun undoRestoresQuestion() {
        val s = ReviewSession(listOf(prompt), SessionMode.Review, Random(1), now = { 0L })
        val q = s.current
        answerCurrent(s, "lfie!!", "がく")
        assertTrue(s.undo())
        assertEquals(q, s.current)
        assertEquals(0, s.tally(key).meaningWrong + s.tally(key).readingWrong)
    }

    @Test fun shakeDoesNotCount() {
        val s = ReviewSession(listOf(prompt), SessionMode.Review, Random(1), now = { 0L }, keepPairsTogether = true)
        while (s.current!!.kind != QuestionKind.Reading) answerCurrent(s, "life", "せい")
        assertIs<Verdict.Shake>(s.answer("しょう").verdict)
        assertEquals(0, s.tally(key).readingWrong)
    }

    @Test fun examOneAttemptNoUndo() {
        val s = ReviewSession(listOf(prompt), SessionMode.Exam, Random(1), now = { 0L }, keepPairsTogether = true)
        answerCurrent(s, "death", "がく")
        answerCurrent(s, "life", "せい")
        assertTrue(s.isDone)
        assertFalse(s.undo())
        assertFalse(s.firstTryCorrect(key))
    }

    @Test fun examSecondShakeCountsAsWrong() {
        val s = ReviewSession(listOf(prompt), SessionMode.Exam, Random(1), now = { 0L }, keepPairsTogether = true)
        while (s.current!!.kind != QuestionKind.Reading) answerCurrent(s, "life", "せい")
        assertIs<Verdict.Shake>(s.answer("しょう").verdict)
        assertEquals(Verdict.Wrong, s.answer("しょう").verdict)
    }

    @Test fun forfeitCountsWrong() {
        val s = ReviewSession(listOf(prompt), SessionMode.Exam, Random(1), now = { 0L }, keepPairsTogether = true)
        s.forfeit()
        s.forfeit()
        assertTrue(s.isDone)
        assertFalse(s.firstTryCorrect(key))
    }
}

class StrokeMatcherTest {
    // A horizontal stroke (一) and a vertical one (丨), in KanjiVG's 109-unit box.
    private val horizontal = ReferenceStroke.parse(0, "㇐", "15 55,40 55 70 55 95 55")
    private val vertical = ReferenceStroke.parse(1, "㇑", "55 15,55 40 55 70 55 95")
    private val matcher = StrokeMatcher()

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, n: Int = 20) =
        (0..n).map { Pt(x0 + (x1 - x0) * it / n, y0 + (y1 - y0) * it / n) }

    @Test fun correctStroke() { assertEquals(StrokeResult.Correct, matcher.check(line(17f, 57f, 93f, 53f), horizontal, listOf(vertical))) }
    @Test fun reversedStroke() { assertEquals(StrokeResult.WrongDirection, matcher.check(line(95f, 55f, 15f, 55f), horizontal, listOf(vertical))) }
    @Test fun outOfOrder() { assertIs<StrokeResult.WrongOrder>(matcher.check(line(55f, 15f, 55f, 95f), horizontal, listOf(vertical))) }
    @Test fun wrongShape() { assertEquals(StrokeResult.WrongShape, matcher.check(line(15f, 15f, 95f, 95f), horizontal, listOf(vertical))) }
    @Test fun tap() { assertEquals(StrokeResult.TooShort, matcher.check(listOf(Pt(50f, 50f)), horizontal, emptyList())) }
}
