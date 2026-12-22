package dev.laxa.mojimichi.data.user

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.stroke.Strictness
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

enum class ThemeMode { System, Light, Dark }
enum class ReviewOrder { Random, LowestStageFirst, KanjiFirst }

/** All user settings, with defaults. Stored as key/value rows in user.db so backups include them. */
data class AppSettings(
    val onboarded: Boolean = false,
    /** Set by onboarding when the learner chose the placement test; cleared when it opens. */
    val pendingPlacement: Boolean = false,
    val appLang: Lang = Lang.English,
    val meaningLang: Lang = Lang.English,
    val acceptEnglishWhileDraft: Boolean = true,
    val currentLevel: Int = 1,
    /** New kanji per day (components and words count half); [NO_LIMIT] by default. */
    val dailyNewLimit: Int = AppSettings.NO_LIMIT,
    /** Lessons pause while this many items are at Seed. */
    val seedLimit: Int = 150,
    val desiredRetention: Double = 0.9,
    val lessonBatchSize: Int = 5,
    val reviewOrder: ReviewOrder = ReviewOrder.Random,
    val writingEnabled: Boolean = false,
    /** New writing kanji per day, separate from reading lessons. */
    val writingDailyLimit: Int = 5,
    /** Writing lessons pause while this many writing items are at Seed. */
    val writingSeedLimit: Int = 30,
    val writingStrictness: Strictness = Strictness.Normal,
    /** Keep the learner's own ink for accepted strokes instead of redrawing the model stroke. */
    val writingFreehand: Boolean = false,
    val extraVocabulary: Boolean = false,
    /** Off: no component lessons or reviews, and kanji don't wait for their components. */
    val learnComponents: Boolean = true,
    val examSeconds: Int = 30,
    val examPassPercent: Int = 90,
    val verificationsPerDay: Int = 40,
    val theme: ThemeMode = ThemeMode.System,
    val remindersEnabled: Boolean = true,
    val autoplayAudio: Boolean = false,
    val backupFolderUri: String? = null,
    val lastSnapshotAt: Long = 0,
    val lastExportAt: Long = 0,
    val lastFolderBackupAt: Long = 0,
    val vacationStartedAt: Long = 0,
) {
    companion object {
        const val NO_LIMIT = 9999
    }
}

class SettingsRepository(
    private val db: UserDatabase,
    private val io: CoroutineDispatcher,
    /** Defaults for a fresh install, e.g. languages taken from the phone. */
    private val defaults: AppSettings = AppSettings(),
) {
    private val q get() = db.userContentQueries

    val settings: Flow<AppSettings> = q.allSettings().asFlow().mapToList(io).map { rows -> parse(rows.associate { it.key to it.value_ }, defaults) }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) = withContext(io) {
        val before = parse(q.allSettings().executeAsList().associate { it.key to it.value_ }, defaults)
        val after = transform(before)
        db.transaction { serialize(after).forEach { (k, v) -> q.putSetting(k, v) } }
    }

    /** Raw rows for backups. */
    suspend fun raw(): Map<String, String> = withContext(io) { q.allSettings().executeAsList().associate { it.key to it.value_ } }

    suspend fun replaceRaw(values: Map<String, String>) = withContext(io) {
        db.transaction {
            q.deleteSettings()
            values.forEach { (k, v) -> q.putSetting(k, v) }
        }
    }

    companion object {
        fun parse(m: Map<String, String>, d: AppSettings = AppSettings()): AppSettings {
            fun int(key: String, def: Int) = m[key]?.toIntOrNull() ?: def
            fun long(key: String, def: Long) = m[key]?.toLongOrNull() ?: def
            fun bool(key: String, def: Boolean) = m[key]?.toBooleanStrictOrNull() ?: def
            return AppSettings(
                onboarded = bool("onboarded", d.onboarded),
                pendingPlacement = bool("pending_placement", d.pendingPlacement),
                appLang = m["app_lang"]?.let(Lang::of) ?: d.appLang,
                meaningLang = m["meaning_lang"]?.let(Lang::of)?.takeIf { it.hasMeanings } ?: d.meaningLang,
                acceptEnglishWhileDraft = bool("accept_english_while_draft", d.acceptEnglishWhileDraft),
                currentLevel = int("current_level", d.currentLevel),
                // Both limits moved to new keys when their defaults changed (15 -> no limit, 100 -> 150):
                // a learner who kept an old default gets the new one, a chosen value is kept.
                dailyNewLimit = m["new_per_day"]?.toIntOrNull() ?: m["daily_new_limit"]?.toIntOrNull()?.takeIf { it != 15 } ?: d.dailyNewLimit,
                seedLimit = m["seed_limit"]?.toIntOrNull() ?: m["apprentice_limit"]?.toIntOrNull()?.takeIf { it != 100 } ?: d.seedLimit,
                desiredRetention = m["desired_retention"]?.toDoubleOrNull() ?: d.desiredRetention,
                lessonBatchSize = int("lesson_batch_size", d.lessonBatchSize),
                reviewOrder = m["review_order"]?.let { v -> ReviewOrder.entries.firstOrNull { it.name == v } } ?: d.reviewOrder,
                writingEnabled = bool("writing_enabled", d.writingEnabled),
                writingDailyLimit = int("writing_daily_limit", d.writingDailyLimit),
                writingSeedLimit = int("writing_seed_limit", d.writingSeedLimit),
                writingStrictness = m["writing_strictness"]?.let { v -> Strictness.entries.firstOrNull { it.name == v } } ?: d.writingStrictness,
                writingFreehand = bool("writing_freehand", d.writingFreehand),
                extraVocabulary = bool("extra_vocabulary", d.extraVocabulary),
                learnComponents = bool("learn_components", d.learnComponents),
                examSeconds = int("exam_seconds", d.examSeconds),
                examPassPercent = int("exam_pass_percent", d.examPassPercent),
                verificationsPerDay = int("verifications_per_day", d.verificationsPerDay),
                theme = m["theme"]?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: d.theme,
                remindersEnabled = bool("reminders_enabled", d.remindersEnabled),
                autoplayAudio = bool("autoplay_audio", d.autoplayAudio),
                backupFolderUri = m["backup_folder_uri"]?.takeIf { it.isNotEmpty() },
                lastSnapshotAt = long("last_snapshot_at", 0),
                lastExportAt = long("last_export_at", 0),
                lastFolderBackupAt = long("last_folder_backup_at", 0),
                vacationStartedAt = long("vacation_started_at", 0),
            )
        }

        fun serialize(s: AppSettings): Map<String, String> = mapOf(
            "onboarded" to s.onboarded.toString(),
            "pending_placement" to s.pendingPlacement.toString(),
            "app_lang" to s.appLang.code,
            "meaning_lang" to s.meaningLang.code,
            "accept_english_while_draft" to s.acceptEnglishWhileDraft.toString(),
            "current_level" to s.currentLevel.toString(),
            "new_per_day" to s.dailyNewLimit.toString(),
            "seed_limit" to s.seedLimit.toString(),
            "desired_retention" to s.desiredRetention.toString(),
            "lesson_batch_size" to s.lessonBatchSize.toString(),
            "review_order" to s.reviewOrder.name,
            "writing_enabled" to s.writingEnabled.toString(),
            "writing_daily_limit" to s.writingDailyLimit.toString(),
            "writing_seed_limit" to s.writingSeedLimit.toString(),
            "writing_strictness" to s.writingStrictness.name,
            "writing_freehand" to s.writingFreehand.toString(),
            "extra_vocabulary" to s.extraVocabulary.toString(),
            "learn_components" to s.learnComponents.toString(),
            "exam_seconds" to s.examSeconds.toString(),
            "exam_pass_percent" to s.examPassPercent.toString(),
            "verifications_per_day" to s.verificationsPerDay.toString(),
            "theme" to s.theme.name,
            "reminders_enabled" to s.remindersEnabled.toString(),
            "autoplay_audio" to s.autoplayAudio.toString(),
            "backup_folder_uri" to (s.backupFolderUri ?: ""),
            "last_snapshot_at" to s.lastSnapshotAt.toString(),
            "last_export_at" to s.lastExportAt.toString(),
            "last_folder_backup_at" to s.lastFolderBackupAt.toString(),
            "vacation_started_at" to s.vacationStartedAt.toString(),
        )

        /** Settings that belong to this device rather than to the learner; never restored from a backup. */
        val DEVICE_KEYS = setOf("backup_folder_uri", "last_snapshot_at", "last_export_at", "last_folder_backup_at")
    }
}
