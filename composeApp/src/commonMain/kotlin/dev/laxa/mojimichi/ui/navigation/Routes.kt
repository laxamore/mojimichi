package dev.laxa.mojimichi.ui.navigation

import kotlinx.serialization.Serializable

/** Type-safe navigation destinations. */
sealed interface Route

@Serializable data object HomeRoute : Route
@Serializable data object StudyRoute : Route
@Serializable data object DictionaryRoute : Route
@Serializable data object ListsRoute : Route
@Serializable data object SettingsRoute : Route

@Serializable data object LessonsRoute : Route

/** Reviews: due items, or practice from a source that doesn't change the schedule. */
@Serializable data class ReviewsRoute(val practice: String? = null, val listId: Long = 0, val level: Int = 0) : Route

/** Writing: "lessons", "reviews" or practice of one kanji. */
@Serializable data class WritingRoute(val mode: String, val literal: String = "") : Route

@Serializable data class ExamRoute(val level: Int) : Route
@Serializable data object PlacementRoute : Route
@Serializable data class ItemCheckRoute(val key: String) : Route

@Serializable data class KanjiRoute(val literal: String) : Route
@Serializable data class WordRoute(val entSeq: Long, val form: String) : Route
@Serializable data class ComponentRoute(val id: String) : Route
@Serializable data class LevelRoute(val level: Int) : Route
@Serializable data class ListDetailRoute(val id: Long) : Route
@Serializable data object BackupRoute : Route
@Serializable data object AboutRoute : Route
@Serializable data object LibrariesRoute : Route
@Serializable data object StatsRoute : Route
@Serializable data object LeechesRoute : Route

object Practice {
    const val MISTAKES = "mistakes"
    const val LEECHES = "leeches"
    const val LIST = "list"
    const val LEVEL = "level"
}
