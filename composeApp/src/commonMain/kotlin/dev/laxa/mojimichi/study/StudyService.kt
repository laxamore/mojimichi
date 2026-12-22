package dev.laxa.mojimichi.study

import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.path.LearningPath
import dev.laxa.mojimichi.core.path.LevelProgress
import dev.laxa.mojimichi.core.path.ProgressSnapshot
import dev.laxa.mojimichi.core.path.Progression
import dev.laxa.mojimichi.core.skip.ExamAnswer
import dev.laxa.mojimichi.core.skip.ExamResult
import dev.laxa.mojimichi.core.skip.ExamRules
import dev.laxa.mojimichi.core.skip.LevelExam
import dev.laxa.mojimichi.core.skip.LevelExams
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.core.srs.Fsrs
import dev.laxa.mojimichi.core.srs.Grade
import dev.laxa.mojimichi.core.srs.HOUR_MS
import dev.laxa.mojimichi.core.srs.ReviewOutcome
import dev.laxa.mojimichi.core.srs.Scheduler
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.LevelSkipRecord
import dev.laxa.mojimichi.data.user.LogEntry
import dev.laxa.mojimichi.data.user.ReviewOrder
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.platform.ReminderScheduler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

data class Dashboard(
    val level: Int,
    val levelCount: Int,
    val levelProgress: LevelProgress,
    val lessonsAvailable: Int,
    val lessonsWaiting: Int,
    val reviewsDue: Int,
    val nextReviewAt: Long?,
    val forecastHours: List<Int>,
    val forecastDays: List<Int>,
    val stageCounts: Map<Stage, Int>,
    val pausedForWorkload: Boolean,
    val dailyLimitReached: Boolean,
    /** Writing lessons that can be started today (after the writing limits). */
    val writingLessons: Int,
    val writingLessonsWaiting: Int,
    val writingPaused: Boolean,
    val writingDailyLimitReached: Boolean,
    val leeches: Int,
    val skippedLevels: Int,
    val awaitingVerification: Int,
)

enum class ExamAvailability { Available, CoolingDown, AlreadyPassed, NotAhead }

/**
 * The study rules in one place: unlocking, lessons, reviews, writing, level exams, item checks
 * and verification. Every change goes through [mutex] so concurrent screens can't race.
 */
class StudyService(
    private val dict: DictionaryRepository,
    private val study: StudyRepository,
    private val settingsRepo: SettingsRepository,
    private val clock: AppClock,
    private val reminders: ReminderScheduler,
) {
    private val mutex = Mutex()
    private var pathCache: LearningPath? = null

    suspend fun path(): LearningPath = pathCache ?: dict.learningPath().also { pathCache = it }

    private fun scheduler(s: AppSettings) = Scheduler(Fsrs(desiredRetention = s.desiredRetention.coerceIn(0.75, 0.97)))

    fun examRules(s: AppSettings) = ExamRules(
        kanjiPassShare = s.examPassPercent / 100.0,
        wordPassShare = s.examPassPercent / 100.0,
        secondsPerQuestion = s.examSeconds.takeIf { it > 0 },
        verificationsPerDay = s.verificationsPerDay,
    )

    // ------------------------------------------------------------------ unlocking

    /** Applies level-ups and creates cards for newly unlocked items. Safe to call often. */
    suspend fun sync(): Unit = mutex.withLock { syncLocked() }

    private suspend fun syncLocked() {
        val s = settingsRepo.current()
        val path = path()
        val progression = Progression(path)
        // Cards that graduated before passing meant finishing the learning steps (it used to take a
        // week-long interval) count as passed now.
        val graduated = study.allCards().filter { it.state == CardState.Review && !it.passed }
        if (graduated.isNotEmpty()) study.saveAll(graduated.map { it.copy(passed = true) })
        val passed = study.passedKeys()
        val skipped = study.levelSkips().filter { it.status == "passed" }.map { it.level }.toSet()
        val level = progression.levelAfterLevelUps(s.currentLevel, passed, skipped)
        if (level != s.currentLevel) settingsRepo.update { it.copy(currentLevel = level) }

        var existing = study.allCards()
        if (!s.learnComponents) {
            // Components already in study rest while the setting is off (they keep their progress).
            val active = existing.filter { it.type == ItemType.Component && it.state != CardState.Suspended }
            if (active.isNotEmpty()) {
                study.saveAll(active.map { it.copy(state = CardState.Suspended) })
                existing = study.allCards()
            }
        }
        val unlocked = existing.filter { it.skill == Skill.Recognition }.map { it.key }.toSet()
        val now = clock.now()
        val fresh = progression.newlyUnlocked(ProgressSnapshot(level, unlocked, passed, s.extraVocabulary, s.learnComponents)).map { item ->
            Card(key = item.key, skill = Skill.Recognition, level = item.level, state = CardState.Lesson, unlockedAt = now, cachedText = item.key.text)
        }
        if (fresh.isNotEmpty()) study.saveAll(fresh)

        if (s.writingEnabled) {
            val haveWriting = existing.filter { it.skill == Skill.Writing }.map { it.key }.toSet()
            val candidates = existing.filter { it.skill == Skill.Recognition && it.type == ItemType.Kanji && it.passed && it.key !in haveWriting }
            if (candidates.isNotEmpty()) {
                val withStrokes = dict.kanjiMany(candidates.map { it.key.text }).filter { it.hasStrokes }.map { it.literal }.toSet()
                study.saveAll(
                    candidates.filter { it.key.text in withStrokes }.map {
                        Card(key = it.key, skill = Skill.Writing, level = it.level, state = CardState.Lesson, unlockedAt = now, cachedText = it.cachedText)
                    },
                )
            }
        }
        scheduleReminder()
    }

    private suspend fun scheduleReminder() {
        val s = settingsRepo.current()
        if (!s.remindersEnabled) {
            reminders.cancel()
            return
        }
        val now = clock.now()
        val next = study.upcomingDue(now, now + 30 * DAY_MS).minOrNull()
        reminders.schedule(next)
    }

    // ------------------------------------------------------------------ dashboard

    suspend fun dashboard(): Dashboard {
        val s = settingsRepo.current()
        val path = path()
        val now = clock.now()
        val cards = study.allCards()
        val passed = cards.filter { it.skill == Skill.Recognition && it.passed }.map { it.key }.toSet()
        val reviewing = cards.filter { it.state in REVIEWABLE }
        val due = reviewing.count { (it.due ?: Long.MAX_VALUE) <= now }
        val hours = IntArray(24)
        val days = IntArray(7)
        reviewing.forEach { c ->
            val d = c.due ?: return@forEach
            if (d > now) {
                val h = ((d - now) / HOUR_MS).toInt()
                if (h < 24) hours[h]++
                val day = ((d - now) / DAY_MS).toInt()
                if (day < 7) days[day]++
            }
        }
        val waiting = cards.filter { it.state == CardState.Lesson && it.skill == Skill.Recognition }
        val allowance = lessonAllowance(s, cards)
        val writingWaiting = cards.count { it.skill == Skill.Writing && it.state == CardState.Lesson }
        val writingAllowance = writingAllowance(s, cards)
        val writingPaused = writingSeedCount(cards) >= s.writingSeedLimit
        val skips = study.levelSkips()
        return Dashboard(
            level = s.currentLevel,
            levelCount = path.levelCount,
            levelProgress = Progression(path).levelProgress(s.currentLevel, passed),
            lessonsAvailable = minOf(waiting.size, allowance.coerceAtLeast(0)),
            lessonsWaiting = waiting.size,
            reviewsDue = due,
            nextReviewAt = reviewing.mapNotNull { it.due }.filter { it > now }.minOrNull(),
            forecastHours = hours.toList(),
            forecastDays = days.toList(),
            stageCounts = cards.filter { it.skill == Skill.Recognition }.groupingBy { it.stage }.eachCount(),
            pausedForWorkload = seedCount(cards) >= s.seedLimit,
            dailyLimitReached = waiting.isNotEmpty() && allowance <= 0 && seedCount(cards) < s.seedLimit,
            writingLessons = minOf(writingWaiting, writingAllowance),
            writingLessonsWaiting = writingWaiting,
            writingPaused = writingWaiting > 0 && writingPaused,
            writingDailyLimitReached = writingWaiting > 0 && writingAllowance == 0 && !writingPaused,
            leeches = cards.count { it.leech && it.state != CardState.Suspended },
            skippedLevels = skips.count { it.status == "passed" },
            awaitingVerification = cards.count { it.state == CardState.Verify },
        )
    }

    private fun seedCount(cards: List<Card>) =
        cards.count { it.skill == Skill.Recognition && it.state in REVIEWABLE && it.state != CardState.Verify && it.stage == Stage.Seed }

    private fun writingSeedCount(cards: List<Card>) =
        cards.count { it.skill == Skill.Writing && it.state != CardState.Lesson && it.stage == Stage.Seed }

    /**
     * Writing lessons still allowed today. Writing has its own daily limit and its own pause, so a
     * reading course that races ahead can unlock many writing cards without them flooding reviews.
     */
    private suspend fun writingAllowance(s: AppSettings, cards: List<Card>): Int {
        if (writingSeedCount(cards) >= s.writingSeedLimit) return 0
        val startedToday = study.logsSince(clock.dayStart()).count { it.kind == "lesson" && it.skill == Skill.Writing }
        return (s.writingDailyLimit - startedToday).coerceAtLeast(0)
    }

    /** New items still allowed today, in kanji-equivalents (components and words count half). */
    private suspend fun lessonAllowance(s: AppSettings, cards: List<Card>): Int {
        if (seedCount(cards) >= s.seedLimit) return 0
        val startedToday = study.logsSince(clock.dayStart())
            .filter { it.kind == "lesson" && it.skill == Skill.Recognition }
            .sumOf { if (it.key.type == ItemType.Kanji) 2 else 1 }
        val remainingHalves = s.dailyNewLimit * 2 - startedToday
        if (remainingHalves <= 0) return 0
        var budget = remainingHalves
        var count = 0
        for (c in cards.filter { it.state == CardState.Lesson && it.skill == Skill.Recognition }.sortedWith(LESSON_ORDER)) {
            val cost = if (c.type == ItemType.Kanji) 2 else 1
            if (cost > budget) break
            budget -= cost
            count++
        }
        return count
    }

    // ------------------------------------------------------------------ lessons

    suspend fun nextLessonBatch(): List<Card> {
        val s = settingsRepo.current()
        val cards = study.allCards()
        val allowance = lessonAllowance(s, cards)
        return study.lessonQueue().take(minOf(s.lessonBatchSize, allowance))
    }

    suspend fun nextWritingLessonBatch(): List<Card> {
        val s = settingsRepo.current()
        val allowance = writingAllowance(s, study.allCards())
        return study.writingLessonQueue().take(minOf(s.lessonBatchSize, allowance))
    }

    /** Items the learner picks themselves (lesson picker), ignoring order but not the limits. */
    suspend fun lessonQueue(): List<Card> = study.lessonQueue()

    suspend fun completeLessons(keys: List<ItemKey>, skill: Skill = Skill.Recognition) = mutex.withLock {
        val s = settingsRepo.current()
        val sched = scheduler(s)
        val now = clock.now()
        for (key in keys) {
            val card = study.card(key, skill) ?: continue
            if (card.state != CardState.Lesson) continue
            val out = sched.completeLesson(card, now)
            study.record(out.card, log(out, "lesson", now, 0))
        }
        scheduleReminder()
    }

    // ------------------------------------------------------------------ reviews

    suspend fun dueCards(skill: Skill? = null): List<Card> {
        val s = settingsRepo.current()
        val now = clock.now()
        val due = study.due(now).filter { skill == null || it.skill == skill }
        return when (s.reviewOrder) {
            ReviewOrder.Random -> due.shuffled()
            ReviewOrder.LowestStageFirst -> due.sortedBy { it.stage.ordinal }
            ReviewOrder.KanjiFirst -> due.sortedBy { if (it.type == ItemType.Word) 1 else 0 }
        }
    }

    /** Records a finished review of [key]. Returns the new card state. */
    suspend fun submitReview(key: ItemKey, skill: Skill, meaningWrong: Int, readingWrong: Int, durationMs: Long, grade: Grade? = null): Card? =
        mutex.withLock {
            val s = settingsRepo.current()
            val card = study.card(key, skill) ?: return@withLock null
            val now = clock.now()
            val correct = meaningWrong == 0 && readingWrong == 0
            val result = when (card.state) {
                CardState.Verify -> {
                    if (correct) {
                        val out = scheduler(s).proven(card, now)
                        study.record(out.card, log(out, "verify", now, durationMs, meaningWrong, readingWrong))
                        out.card
                    } else {
                        val failed = scheduler(s).failedProof(card)
                        study.record(failed, LogEntry(newUuid(), key, skill, now, 1, "verify", 0.0, 0.0, durationMs, meaningWrong, readingWrong, 0))
                        card.level?.let { checkReopen(it) }
                        failed
                    }
                }
                CardState.Learning, CardState.Relearning, CardState.Review -> {
                    val g = grade ?: if (correct) Grade.Good else Grade.Again
                    val out = scheduler(s).answer(card, g, now)
                    study.record(out.card, log(out, "review", now, durationMs, meaningWrong, readingWrong))
                    out.card
                }
                else -> card
            }
            syncLocked()
            result
        }

    /** Writing review: graded from stroke mistakes. */
    suspend fun submitWriting(key: ItemKey, strokeMisses: Int, revealed: Boolean, durationMs: Long): Card? = mutex.withLock {
        val s = settingsRepo.current()
        val card = study.card(key, Skill.Writing) ?: return@withLock null
        val now = clock.now()
        val grade = when {
            revealed -> Grade.Again
            strokeMisses == 0 -> Grade.Good
            strokeMisses <= 2 -> Grade.Hard
            else -> Grade.Again
        }
        val out = scheduler(s).answer(card, grade, now)
        study.record(out.card, log(out, "review", now, durationMs, strokeMisses = strokeMisses))
        scheduleReminder()
        out.card
    }

    // ------------------------------------------------------------------ level skipping

    suspend fun examAvailability(level: Int): ExamAvailability {
        val s = settingsRepo.current()
        if (level < s.currentLevel) return ExamAvailability.NotAhead
        val record = study.levelSkip(level)
        return when {
            record?.status == "passed" -> ExamAvailability.AlreadyPassed
            record != null && record.nextAttemptAt > clock.now() -> ExamAvailability.CoolingDown
            else -> ExamAvailability.Available
        }
    }

    suspend fun buildExam(level: Int): LevelExam = LevelExams.build(path(), level, examRules(settingsRepo.current()))

    suspend fun applyExam(exam: LevelExam, answers: List<ExamAnswer>): ExamResult = mutex.withLock {
        val s = settingsRepo.current()
        val rules = examRules(s)
        val result = LevelExams.score(exam, answers, rules)
        val now = clock.now()
        val previous = study.levelSkip(exam.level)
        study.putLevelSkip(
            LevelSkipRecord(
                level = exam.level,
                status = if (result.passed) "passed" else "failed",
                attempts = (previous?.attempts ?: 0) + 1,
                lastAttemptAt = now,
                nextAttemptAt = if (result.passed) now else now + rules.retryAfterMs,
                kanjiScore = result.kanjiScore,
                wordScore = result.wordScore,
            ),
        )
        if (!result.passed) return@withLock result

        val path = path()
        val sched = scheduler(s)
        val byKey = answers.associateBy { it.key }
        for (item in path.level(exam.level).filter { !it.extraTrack }) {
            val existing = study.card(item.key)
            if (existing != null && existing.state != CardState.Lesson) continue
            val base = existing ?: Card(item.key, Skill.Recognition, item.level, CardState.Lesson, unlockedAt = now, cachedText = item.key.text)
            when {
                item.type == ItemType.Component -> study.record(sched.proven(base, now).card, LogEntry(newUuid(), item.key, Skill.Recognition, now, 3, "exam", 0.0, 0.0, 0, 0, 0, 0))
                byKey[item.key]?.correct == true -> {
                    val out = sched.proven(base, now)
                    study.record(out.card, log(out, "exam", now, 0))
                }
                byKey[item.key] != null -> study.save(sched.failedProof(base))
                else -> study.save(base.copy(state = CardState.Verify))
            }
        }
        spreadVerification(rules.verificationsPerDay)
        if (exam.level >= s.currentLevel) settingsRepo.update { it.copy(currentLevel = maxOf(it.currentLevel, exam.level + 1).coerceAtMost(path.levelCount)) }
        syncLocked()
        result
    }

    /** Spreads verification cards over the coming days, at most [perDay] a day. */
    private suspend fun spreadVerification(perDay: Int) {
        val now = clock.now()
        val pending = study.allCards().filter { it.state == CardState.Verify }.sortedWith(compareBy({ it.level ?: 0 }, { it.key.raw }))
        val start = clock.dayStart(now)
        study.saveAll(
            pending.mapIndexed { i, c ->
                val day = i / perDay.coerceAtLeast(1)
                val slot = (i % perDay.coerceAtLeast(1)).toLong() * (10 * HOUR_MS / perDay.coerceAtLeast(1))
                val due = if (day == 0) now + slot / 4 else start + day * DAY_MS + 4 * HOUR_MS + slot
                c.copy(due = due, lastReview = null)
            },
        )
    }

    private suspend fun checkReopen(level: Int) {
        val record = study.levelSkip(level) ?: return
        if (record.status != "passed") return
        val path = path()
        val keys = path.level(level).map { it.key }.toSet()
        val logs = study.allLogs().filter { it.kind == "verify" && it.key in keys }
        val failed = logs.count { it.grade == 1 }
        val verified = logs.size - failed
        if (LevelExams.shouldReopen(verified, failed, examRules(settingsRepo.current()))) {
            study.putLevelSkip(record.copy(status = "reopened"))
            study.saveAll(study.cardsInLevel(level).filter { it.state == CardState.Verify }.map { it.copy(state = CardState.Lesson, due = null) })
        }
    }

    /** "I know this": one question under exam rules. */
    suspend fun applyItemCheck(key: ItemKey, correct: Boolean) = mutex.withLock {
        val s = settingsRepo.current()
        val now = clock.now()
        val existing = study.card(key)
        val base = existing ?: Card(key, Skill.Recognition, path().item(key)?.level, CardState.Lesson, unlockedAt = now, cachedText = key.text)
        if (existing != null && existing.state !in listOf(CardState.Lesson, CardState.Verify)) return@withLock
        if (correct) {
            val out = scheduler(s).proven(base, now)
            study.record(out.card, log(out, "check", now, 0))
        } else {
            study.save(scheduler(s).failedProof(base))
        }
        syncLocked()
    }

    suspend fun recordPlacement(level: Int) {
        study.addPlacement(clock.now(), level)
    }

    // ------------------------------------------------------------------ items from the dictionary

    suspend fun addToStudy(key: ItemKey) = mutex.withLock {
        if (study.card(key) != null) return@withLock
        val now = clock.now()
        study.save(Card(key, Skill.Recognition, path().item(key)?.level, CardState.Lesson, unlockedAt = now, cachedText = key.text))
    }

    /**
     * Turns component study on or off. Off suspends every component card; on brings the suspended
     * ones back where they were, and the components of reached levels unlock again.
     */
    suspend fun setLearnComponents(on: Boolean) {
        mutex.withLock {
            settingsRepo.update { it.copy(learnComponents = on) }
            if (on) {
                val resting = study.allCards().filter { it.type == ItemType.Component && it.state == CardState.Suspended }
                study.saveAll(resting.map { it.copy(state = if (it.stability == null) CardState.Lesson else CardState.Review) })
            }
        }
        sync()
    }

    suspend fun suspend(key: ItemKey, suspended: Boolean) = mutex.withLock {
        val card = study.card(key) ?: return@withLock
        study.save(
            if (suspended) {
                card.copy(state = CardState.Suspended)
            } else {
                card.copy(state = if (card.stability == null) CardState.Lesson else CardState.Review)
            },
        )
    }

    // ------------------------------------------------------------------ vacation

    suspend fun startVacation() = settingsRepo.update { it.copy(vacationStartedAt = clock.now()) }

    suspend fun endVacation() = mutex.withLock {
        val s = settingsRepo.current()
        if (s.vacationStartedAt == 0L) return@withLock
        val shift = clock.now() - s.vacationStartedAt
        study.saveAll(study.allCards().filter { it.due != null }.map { it.copy(due = it.due!! + shift) })
        settingsRepo.update { it.copy(vacationStartedAt = 0) }
        scheduleReminder()
    }

    // ------------------------------------------------------------------ helpers

    @OptIn(ExperimentalUuidApi::class)
    private fun newUuid(): String = Uuid.random().toString()

    private fun log(out: ReviewOutcome, kind: String, now: Long, durationMs: Long, meaningWrong: Int = 0, readingWrong: Int = 0, strokeMisses: Int = 0) =
        LogEntry(newUuid(), out.card.key, out.card.skill, now, out.grade.value, kind, out.elapsedDays, out.scheduledDays, durationMs, meaningWrong, readingWrong, strokeMisses)

    companion object {
        val REVIEWABLE = setOf(CardState.Learning, CardState.Review, CardState.Relearning, CardState.Verify)
        private val LESSON_ORDER = compareBy<Card>({ it.type.ordinal }, { it.level ?: Int.MAX_VALUE }, { it.unlockedAt })
    }
}
