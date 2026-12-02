package dev.laxa.mojimichi.data.user

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import dev.laxa.mojimichi.data.user.Card as CardRow

/** One answer that changed a card, as stored in review_log. */
data class LogEntry(
    val uuid: String,
    val key: ItemKey,
    val skill: Skill,
    val at: Long,
    val grade: Int,
    val kind: String,
    val elapsedDays: Double,
    val scheduledDays: Double,
    val durationMs: Long,
    val meaningWrong: Int,
    val readingWrong: Int,
    val strokeMisses: Int,
)

data class WordList(val id: Long, val name: String, val createdAt: Long, val itemCount: Int)

data class LevelSkipRecord(
    val level: Int,
    val status: String,
    val attempts: Int,
    val lastAttemptAt: Long,
    val nextAttemptAt: Long,
    val kanjiScore: Double,
    val wordScore: Double,
)

/** The learner's progress in user.db. */
class StudyRepository(val db: UserDatabase, private val io: CoroutineDispatcher) {
    private val cards get() = db.cardQueries
    private val logs get() = db.reviewLogQueries
    private val content get() = db.userContentQueries

    // ------------------------------------------------------------------ cards

    suspend fun card(key: ItemKey, skill: Skill = Skill.Recognition): Card? = withContext(io) {
        cards.byKey(key.raw, skill.id).executeAsOneOrNull()?.toDomain()
    }

    suspend fun cardsFor(key: ItemKey): List<Card> = withContext(io) { cards.forItem(key.raw).executeAsList().map { it.toDomain() } }

    suspend fun allCards(): List<Card> = withContext(io) { cards.all().executeAsList().map { it.toDomain() } }

    suspend fun passedKeys(): Set<ItemKey> = withContext(io) { cards.passedKeys().executeAsList().map(::ItemKey).toSet() }

    suspend fun due(now: Long): List<Card> = withContext(io) { cards.dueBefore(now).executeAsList().map { it.toDomain() } }

    fun dueCount(now: Long): Flow<Long> = cards.dueCount(now).asFlow().mapToOne(io)

    fun allCardsFlow(): Flow<List<Card>> = cards.all().asFlow().mapToList(io).let { flow ->
        kotlinx.coroutines.flow.flow { flow.collect { rows -> emit(rows.map { it.toDomain() }) } }
    }

    suspend fun lessonQueue(): List<Card> = withContext(io) { cards.lessonQueue().executeAsList().map { it.toDomain() } }

    suspend fun writingLessonQueue(): List<Card> = withContext(io) { cards.writingLessonQueue().executeAsList().map { it.toDomain() } }

    suspend fun startedSince(dayStart: Long): Long = withContext(io) { cards.startedToday(dayStart).executeAsOne() }

    suspend fun verifiedSince(dayStart: Long): Long = withContext(io) { cards.verifiedToday(dayStart).executeAsOne() }

    suspend fun upcomingDue(from: Long, to: Long): List<Long> = withContext(io) {
        cards.upcomingDue(from, to).executeAsList().mapNotNull { it.due }
    }

    suspend fun cardsInLevel(level: Int): List<Card> = withContext(io) { cards.inLevel(level.toLong()).executeAsList().map { it.toDomain() } }

    suspend fun leeches(): List<Card> = withContext(io) { cards.leeches().executeAsList().map { it.toDomain() } }

    suspend fun save(card: Card) = withContext(io) { cards.upsert(card.toRow()) }

    suspend fun saveAll(list: Collection<Card>) = withContext(io) { db.transaction { list.forEach { cards.upsert(it.toRow()) } } }

    /** Saves a card together with its log entry, atomically. */
    suspend fun record(card: Card, entry: LogEntry) = withContext(io) {
        db.transaction {
            cards.upsert(card.toRow())
            logs.insert(entry.toRow())
        }
    }

    suspend fun delete(key: ItemKey, skill: Skill) = withContext(io) { cards.delete(key.raw, skill.id) }

    // ------------------------------------------------------------------ review log

    suspend fun allLogs(): List<LogEntry> = withContext(io) { logs.all().executeAsList().map { it.toDomain() } }

    suspend fun logsSince(at: Long): List<LogEntry> = withContext(io) { logs.since(at).executeAsList().map { it.toDomain() } }

    suspend fun logsFor(key: ItemKey): List<LogEntry> = withContext(io) { logs.forItem(key.raw).executeAsList().map { it.toDomain() } }

    suspend fun reviewCount(): Long = withContext(io) { logs.count().executeAsOne() }

    suspend fun lastReviewAt(): Long? = withContext(io) { logs.lastAt().executeAsOne().MAX }

    suspend fun dailyCounts(from: Long, offsetMs: Long): List<Triple<Long, Long, Long>> = withContext(io) {
        logs.countByDay(offsetMs, from).executeAsList().map { Triple(it.day ?: 0, it.reviews, it.correct ?: 0) }
    }

    // ------------------------------------------------------------------ synonyms, mnemonics, notes

    suspend fun synonyms(key: ItemKey, lang: Lang): List<String> = withContext(io) { content.synonymsFor(key.raw, lang.code).executeAsList() }
    suspend fun addSynonym(key: ItemKey, lang: Lang, text: String) = withContext(io) { content.addSynonym(key.raw, lang.code, text.trim()) }
    suspend fun removeSynonym(key: ItemKey, lang: Lang, text: String) = withContext(io) { content.removeSynonym(key.raw, lang.code, text) }

    suspend fun userMnemonics(key: ItemKey, lang: Lang): Map<String, String> = withContext(io) {
        content.userMnemonicsFor(key.raw, lang.code).executeAsList().associate { it.kind to it.text }
    }

    suspend fun putUserMnemonic(key: ItemKey, lang: Lang, kind: String, text: String, now: Long) = withContext(io) {
        if (text.isBlank()) content.deleteUserMnemonic(key.raw, lang.code, kind) else content.putUserMnemonic(key.raw, lang.code, kind, text.trim(), now)
    }

    suspend fun note(key: ItemKey): String? = withContext(io) { content.noteFor(key.raw).executeAsOneOrNull()?.text }

    suspend fun putNote(key: ItemKey, text: String, now: Long) = withContext(io) {
        if (text.isBlank()) content.deleteNote(key.raw) else content.putNote(key.raw, text.trim(), now)
    }

    // ------------------------------------------------------------------ lists

    fun lists(): Flow<List<WordList>> = content.allLists().asFlow().mapToList(io).let { flow ->
        kotlinx.coroutines.flow.flow { flow.collect { rows -> emit(rows.map { WordList(it.id, it.name, it.created_at, it.item_count.toInt()) }) } }
    }

    suspend fun createList(name: String, now: Long): Long = withContext(io) {
        db.transactionWithResult {
            content.createList(name.trim(), now)
            content.lastInsertId().executeAsOne()
        }
    }

    suspend fun renameList(id: Long, name: String) = withContext(io) { content.renameList(name.trim(), id) }
    suspend fun deleteList(id: Long) = withContext(io) { content.deleteList(id) }

    suspend fun listItems(id: Long): List<ItemKey> = withContext(io) { content.listItems(id).executeAsList().map { ItemKey(it.item_key) } }

    suspend fun listsContaining(key: ItemKey): Set<Long> = withContext(io) { content.listsContaining(key.raw).executeAsList().toSet() }

    suspend fun addToList(id: Long, key: ItemKey, now: Long) = withContext(io) { content.addToList(id, key.raw, now) }
    suspend fun removeFromList(id: Long, key: ItemKey) = withContext(io) { content.removeFromList(id, key.raw) }

    // ------------------------------------------------------------------ search history

    suspend fun recentSearches(limit: Long = 20): List<String> = withContext(io) { content.recentSearches(limit).executeAsList() }
    suspend fun addSearch(query: String, now: Long) = withContext(io) { content.addSearch(query.trim(), now) }
    suspend fun clearSearches() = withContext(io) { content.clearSearches() }

    // ------------------------------------------------------------------ placement and level skipping

    suspend fun addPlacement(at: Long, level: Int) = withContext(io) { content.addPlacement(at, level.toLong()) }
    suspend fun latestPlacement(): Int? = withContext(io) { content.latestPlacement().executeAsOneOrNull()?.estimated_level?.toInt() }

    suspend fun levelSkips(): List<LevelSkipRecord> = withContext(io) { content.allLevelSkips().executeAsList().map { it.toDomain() } }

    suspend fun levelSkip(level: Int): LevelSkipRecord? = withContext(io) { content.levelSkip(level.toLong()).executeAsOneOrNull()?.toDomain() }

    suspend fun putLevelSkip(r: LevelSkipRecord) = withContext(io) {
        content.putLevelSkip(
            Level_skip(r.level.toLong(), r.status, r.attempts.toLong(), r.lastAttemptAt, r.nextAttemptAt, r.kanjiScore, r.wordScore),
        )
    }

    // ------------------------------------------------------------------ mapping

    private fun CardRow.toDomain() = Card(
        key = ItemKey(item_key),
        skill = Skill.of(skill),
        level = level?.toInt(),
        state = CardState.of(state),
        stability = stability,
        difficulty = difficulty,
        due = due,
        lastReview = last_review,
        learningStep = learning_step.toInt(),
        reps = reps.toInt(),
        lapses = lapses.toInt(),
        leech = leech == 1L,
        passed = passed == 1L,
        unlockedAt = unlocked_at,
        startedAt = started_at,
        cachedText = cached_text,
    )

    private fun Card.toRow() = CardRow(
        item_key = key.raw, skill = skill.id, item_type = type.id, level = level?.toLong(), state = state.id,
        stability = stability, difficulty = difficulty, due = due, last_review = lastReview, learning_step = learningStep.toLong(),
        reps = reps.toLong(), lapses = lapses.toLong(), leech = if (leech) 1 else 0, passed = if (passed) 1 else 0,
        unlocked_at = unlockedAt, started_at = startedAt, cached_text = cachedText,
    )

    private fun Review_log.toDomain() = LogEntry(
        uuid, ItemKey(item_key), Skill.of(skill), at, grade.toInt(), kind, elapsed_days, scheduled_days, duration_ms,
        meaning_wrong.toInt(), reading_wrong.toInt(), stroke_misses.toInt(),
    )

    private fun LogEntry.toRow() = Review_log(
        uuid, key.raw, skill.id, at, grade.toLong(), kind, elapsedDays, scheduledDays, durationMs,
        meaningWrong.toLong(), readingWrong.toLong(), strokeMisses.toLong(),
    )

    private fun Level_skip.toDomain() = LevelSkipRecord(
        level.toInt(), status, attempts.toInt(), last_attempt_at, next_attempt_at, kanji_score, word_score,
    )
}
