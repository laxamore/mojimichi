package dev.laxa.mojimichi.data.backup

import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import dev.laxa.mojimichi.core.srs.Fsrs
import dev.laxa.mojimichi.core.srs.Grade
import dev.laxa.mojimichi.core.srs.Scheduler
import dev.laxa.mojimichi.data.user.LogEntry
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.data.user.UserDatabase
import dev.laxa.mojimichi.platform.BackupStorage
import dev.laxa.mojimichi.study.AppClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/** Backup file format, version [BackupManager.FORMAT_VERSION]: gzip-compressed JSON. */
@Serializable
data class BackupFile(
    val format: Int,
    val appVersion: String,
    val userSchemaVersion: Long,
    val dictVersion: String?,
    val createdAt: Long,
    val device: String,
    val cards: List<CardDto>,
    val logs: List<LogDto>,
    val settings: Map<String, String>,
    val synonyms: List<SynonymDto> = emptyList(),
    val mnemonics: List<MnemonicDto> = emptyList(),
    val notes: List<NoteDto> = emptyList(),
    val lists: List<ListDto> = emptyList(),
    val searches: List<SearchDto> = emptyList(),
    val placements: List<PlacementDto> = emptyList(),
    val levelSkips: List<LevelSkipDto> = emptyList(),
)

@Serializable data class CardDto(
    val key: String, val skill: String, val level: Int?, val state: String, val stability: Double?, val difficulty: Double?,
    val due: Long?, val lastReview: Long?, val learningStep: Int, val reps: Int, val lapses: Int, val leech: Boolean,
    val passed: Boolean, val unlockedAt: Long, val startedAt: Long?, val text: String,
)
@Serializable data class LogDto(
    val uuid: String, val key: String, val skill: String, val at: Long, val grade: Int, val kind: String,
    val elapsedDays: Double, val scheduledDays: Double, val durationMs: Long, val meaningWrong: Int, val readingWrong: Int, val strokeMisses: Int,
)
@Serializable data class SynonymDto(val key: String, val lang: String, val text: String)
@Serializable data class MnemonicDto(val key: String, val lang: String, val kind: String, val text: String, val updatedAt: Long)
@Serializable data class NoteDto(val key: String, val text: String, val updatedAt: Long)
@Serializable data class ListDto(val name: String, val createdAt: Long, val items: List<ListItemDto>)
@Serializable data class ListItemDto(val key: String, val addedAt: Long)
@Serializable data class SearchDto(val query: String, val at: Long)
@Serializable data class PlacementDto(val at: Long, val level: Int)
@Serializable data class LevelSkipDto(
    val level: Int, val status: String, val attempts: Int, val lastAttemptAt: Long, val nextAttemptAt: Long, val kanjiScore: Double, val wordScore: Double,
)

/** Shown before a restore. */
data class BackupPreview(
    val createdAt: Long,
    val device: String,
    val appVersion: String,
    val level: Int,
    val cards: Int,
    val reviews: Int,
    val lastReviewAt: Long?,
)

sealed interface BackupProblem {
    data object Unreadable : BackupProblem
    data class TooNew(val format: Int) : BackupProblem
}

class BackupException(val problem: BackupProblem) : Exception(problem.toString())

enum class RestoreMode { Replace, Merge }

/**
 * Creates and restores backups. Restores always take a safety snapshot first, so they can be undone.
 */
class BackupManager(
    private val db: UserDatabase,
    private val study: StudyRepository,
    private val settings: SettingsRepository,
    private val storage: BackupStorage,
    private val clock: AppClock,
    private val dictVersion: suspend () -> String?,
    private val io: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    // ------------------------------------------------------------------ export

    suspend fun export(): ByteArray = withContext(io) {
        storage.gzip(json.encodeToString(BackupFile.serializer(), collect()).encodeToByteArray())
    }

    fun fileName(at: Long = clock.now(), prefix: String = "mojimichi-backup"): String {
        val t = Instant.fromEpochMilliseconds(at).toLocalDateTime(TimeZone.currentSystemDefault())
        fun p(n: Int) = n.toString().padStart(2, '0')
        return "$prefix-${t.year}-${p(t.month.ordinal + 1)}-${p(t.day)}-${p(t.hour)}${p(t.minute)}$EXTENSION"
    }

    private suspend fun collect(): BackupFile {
        val q = db.userContentQueries
        val listItems = q.allListItems().executeAsList().groupBy { it.list_id }
        return BackupFile(
            format = FORMAT_VERSION,
            appVersion = storage.appVersion,
            userSchemaVersion = UserDatabase.Schema.version,
            dictVersion = dictVersion(),
            createdAt = clock.now(),
            device = storage.deviceName,
            cards = study.allCards().map { it.toDto() },
            logs = study.allLogs().map { it.toDto() },
            settings = settings.raw() - SettingsRepository.DEVICE_KEYS,
            synonyms = q.allSynonyms().executeAsList().map { SynonymDto(it.item_key, it.lang, it.text) },
            mnemonics = q.allUserMnemonics().executeAsList().map { MnemonicDto(it.item_key, it.lang, it.kind, it.text, it.updated_at) },
            notes = q.allNotes().executeAsList().map { NoteDto(it.item_key, it.text, it.updated_at) },
            lists = q.allLists().executeAsList().map { l ->
                ListDto(l.name, l.created_at, listItems[l.id].orEmpty().map { ListItemDto(it.item_key, it.added_at) })
            },
            searches = q.allSearches().executeAsList().map { SearchDto(it.query, it.at) },
            placements = q.allPlacements().executeAsList().map { PlacementDto(it.at, it.estimated_level.toInt()) },
            levelSkips = study.levelSkips().map { LevelSkipDto(it.level, it.status, it.attempts, it.lastAttemptAt, it.nextAttemptAt, it.kanjiScore, it.wordScore) },
        )
    }

    // ------------------------------------------------------------------ read

    fun read(bytes: ByteArray): BackupFile {
        val file = try {
            json.decodeFromString(BackupFile.serializer(), storage.gunzip(bytes).decodeToString())
        } catch (e: Exception) {
            throw BackupException(BackupProblem.Unreadable)
        }
        if (file.format > FORMAT_VERSION) throw BackupException(BackupProblem.TooNew(file.format))
        return file
    }

    fun preview(file: BackupFile) = BackupPreview(
        createdAt = file.createdAt,
        device = file.device,
        appVersion = file.appVersion,
        level = file.settings["current_level"]?.toIntOrNull() ?: 1,
        cards = file.cards.count { it.skill == Skill.Recognition.id },
        reviews = file.logs.size,
        lastReviewAt = file.logs.maxOfOrNull { it.at },
    )

    // ------------------------------------------------------------------ restore

    suspend fun restore(file: BackupFile, mode: RestoreMode, alsoSettings: Boolean) = withContext(io) {
        snapshot(reason = "before-restore")
        when (mode) {
            RestoreMode.Replace -> replace(file)
            RestoreMode.Merge -> merge(file, alsoSettings)
        }
    }

    private suspend fun replace(file: BackupFile) {
        val device = settings.raw().filterKeys { it in SettingsRepository.DEVICE_KEYS }
        db.transaction {
            db.cardQueries.deleteAll()
            db.reviewLogQueries.deleteAll()
            db.userContentQueries.clearUserContent()
            file.cards.forEach { db.cardQueries.upsert(it.toRow()) }
            file.logs.forEach { db.reviewLogQueries.insert(it.toRow()) }
            insertContent(file)
        }
        settings.replaceRaw((file.settings - SettingsRepository.DEVICE_KEYS) + device)
    }

    private suspend fun merge(file: BackupFile, alsoSettings: Boolean) {
        val mine = collect()
        val logs = (mine.logs + file.logs).distinctBy { it.uuid }.sortedWith(compareBy({ it.at }, { it.uuid }))
        val retention = settings.current().desiredRetention
        val cards = replay(mine.cards + file.cards, logs, Scheduler(Fsrs(desiredRetention = retention)))
        val mergedSkips = (mine.levelSkips + file.levelSkips).groupBy { it.level }.map { (_, records) ->
            records.firstOrNull { it.status == "passed" } ?: records.maxBy { it.lastAttemptAt }
        }
        val merged = file.copy(
            cards = cards,
            logs = logs,
            synonyms = (mine.synonyms + file.synonyms).distinct(),
            mnemonics = (mine.mnemonics + file.mnemonics).groupBy { Triple(it.key, it.lang, it.kind) }.map { (_, v) -> v.maxBy { it.updatedAt } },
            notes = (mine.notes + file.notes).groupBy { it.key }.map { (_, v) -> v.maxBy { it.updatedAt } },
            lists = (mine.lists + file.lists).groupBy { it.name }.map { (name, v) ->
                ListDto(name, v.minOf { it.createdAt }, v.flatMap { it.items }.distinctBy { it.key })
            },
            searches = (mine.searches + file.searches).groupBy { it.query }.map { (_, v) -> v.maxBy { it.at } },
            placements = (mine.placements + file.placements).distinct(),
            levelSkips = mergedSkips,
            settings = if (alsoSettings) file.settings else mine.settings,
        )
        val level = maxOf(mine.settings["current_level"]?.toIntOrNull() ?: 1, file.settings["current_level"]?.toIntOrNull() ?: 1)
        replace(merged.copy(settings = merged.settings + ("current_level" to level.toString())))
    }

    /**
     * Rebuilds each card from the merged review history so every review that happened on either
     * device counts. Cards without history (waiting lessons, verifications) are kept as they were.
     */
    private fun replay(cards: List<CardDto>, logs: List<LogDto>, scheduler: Scheduler): List<CardDto> {
        val base = cards.groupBy { it.key to it.skill }.mapValues { (_, v) -> v.maxBy { it.lastReview ?: it.unlockedAt } }
        val byCard = logs.groupBy { it.key to it.skill }
        return base.map { (id, dto) ->
            val history = byCard[id]
            if (history.isNullOrEmpty()) return@map dto
            var card = dto.toDomain().copy(
                state = CardState.Lesson, stability = null, difficulty = null, due = null, lastReview = null,
                learningStep = 0, reps = 0, lapses = 0, leech = false, passed = false,
            )
            for (log in history) {
                card = when {
                    log.kind == "lesson" -> if (card.state == CardState.Lesson) scheduler.completeLesson(card, log.at).card else card
                    log.kind in setOf("exam", "verify", "check") && log.grade >= 3 -> scheduler.proven(card, log.at).card
                    log.kind in setOf("exam", "verify", "check") -> scheduler.failedProof(card)
                    card.state in setOf(CardState.Learning, CardState.Relearning, CardState.Review) ->
                        scheduler.answer(card, Grade.of(log.grade), log.at).card
                    else -> card
                }
            }
            if (dto.state == CardState.Suspended.id) card = card.copy(state = CardState.Suspended)
            card.copy(passed = card.passed || cards.any { it.key == dto.key && it.skill == dto.skill && it.passed }).toDto()
        }
    }

    private fun insertContent(file: BackupFile) {
        val q = db.userContentQueries
        file.synonyms.forEach { q.addSynonym(it.key, it.lang, it.text) }
        file.mnemonics.forEach { q.putUserMnemonic(it.key, it.lang, it.kind, it.text, it.updatedAt) }
        file.notes.forEach { q.putNote(it.key, it.text, it.updatedAt) }
        file.lists.forEach { l ->
            q.createList(l.name, l.createdAt)
            val id = q.lastInsertId().executeAsOne()
            l.items.forEach { q.addToList(id, it.key, it.addedAt) }
        }
        file.searches.forEach { q.addSearch(it.query, it.at) }
        file.placements.forEach { q.addPlacement(it.at, it.level.toLong()) }
        file.levelSkips.forEach {
            q.putLevelSkip(
                dev.laxa.mojimichi.data.user.Level_skip(it.level.toLong(), it.status, it.attempts.toLong(), it.lastAttemptAt, it.nextAttemptAt, it.kanjiScore, it.wordScore),
            )
        }
    }

    // ------------------------------------------------------------------ snapshots

    /** Writes an automatic snapshot and prunes old ones (keeps 7 daily + 4 weekly). */
    suspend fun snapshot(reason: String = "daily"): String = withContext(io) {
        val now = clock.now()
        val name = fileName(now, "snapshot-$reason")
        storage.writeSnapshot(name, export())
        prune(storage.listSnapshots()) { storage.deleteSnapshot(it) }
        settings.update { it.copy(lastSnapshotAt = now) }
        name
    }

    suspend fun snapshots(): List<String> = storage.listSnapshots().sortedDescending()

    suspend fun readSnapshot(name: String): BackupFile? = storage.readSnapshot(name)?.let(::read)

    /** Daily backup into the learner's chosen folder (e.g. one synced by Google Drive). */
    suspend fun backupToFolder(): Boolean = withContext(io) {
        val uri = settings.current().backupFolderUri ?: return@withContext false
        val ok = storage.writeToFolder(uri, fileName(), export())
        if (ok) {
            prune(storage.listFolder(uri).filter { it.startsWith("mojimichi-backup") }) { storage.deleteFromFolder(uri, it) }
            settings.update { it.copy(lastFolderBackupAt = clock.now()) }
        }
        ok
    }

    suspend fun markExported() = settings.update { it.copy(lastExportAt = clock.now()) }

    /** Keeps the newest 7 files plus the newest file of each of the 4 weeks before them. */
    private suspend fun prune(names: List<String>, delete: suspend (String) -> Unit) {
        val (safety, regular) = names.filter { it.endsWith(EXTENSION) }.sortedByDescending { dateOf(it) ?: "" }
            .partition { it.contains("before-restore") }
        val keep = regular.take(7).toMutableSet()
        regular.drop(7).groupBy { weekOf(it) }.entries.sortedByDescending { it.key }.take(4).forEach { keep += it.value.first() }
        regular.filter { it !in keep }.forEach { delete(it) }
        safety.drop(3).forEach { delete(it) }
    }

    private fun dateOf(name: String): String? = DATE.find(name)?.value

    private fun weekOf(name: String): Long = dateOf(name)?.let { LocalDate.parse(it.take(10)).toEpochDays() / 7L } ?: 0L

    companion object {
        private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}-\\d{4}")
        const val FORMAT_VERSION = 1
        const val EXTENSION = ".mojimichi"
    }
}

private fun Card.toDto() = CardDto(
    key.raw, skill.id, level, state.id, stability, difficulty, due, lastReview, learningStep, reps, lapses, leech, passed, unlockedAt, startedAt, cachedText,
)

private fun CardDto.toDomain() = Card(
    ItemKey(key), Skill.of(skill), level, CardState.of(state), stability, difficulty, due, lastReview, learningStep, reps, lapses, leech, passed,
    unlockedAt, startedAt, text,
)

private fun CardDto.toRow() = dev.laxa.mojimichi.data.user.Card(
    key, skill, ItemKey(key).type.id, level?.toLong(), state, stability, difficulty, due, lastReview, learningStep.toLong(), reps.toLong(),
    lapses.toLong(), if (leech) 1 else 0, if (passed) 1 else 0, unlockedAt, startedAt, text,
)

private fun LogEntry.toDto() = LogDto(
    uuid, key.raw, skill.id, at, grade, kind, elapsedDays, scheduledDays, durationMs, meaningWrong, readingWrong, strokeMisses,
)

private fun LogDto.toRow() = dev.laxa.mojimichi.data.user.Review_log(
    uuid, key, skill, at, grade.toLong(), kind, elapsedDays, scheduledDays, durationMs, meaningWrong.toLong(), readingWrong.toLong(), strokeMisses.toLong(),
)
