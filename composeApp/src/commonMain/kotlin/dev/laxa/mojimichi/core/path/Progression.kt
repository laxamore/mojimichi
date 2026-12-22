package dev.laxa.mojimichi.core.path

import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType

/** An item of the learning path as stored in the dictionary. */
data class PathItem(val seq: Int, val level: Int, val key: ItemKey, val extraTrack: Boolean) {
    val type: ItemType get() = key.type
}

/** The learning path with its prerequisites, loaded once from the dictionary. */
class LearningPath(items: List<PathItem>, prerequisites: Map<ItemKey, List<ItemKey>>) {
    val items: List<PathItem> = items.sortedBy { it.seq }
    private val prereqs = prerequisites
    private val byKey = this.items.associateBy { it.key }
    private val byLevel = this.items.groupBy { it.level }
    val levelCount: Int = this.items.filter { !it.extraTrack }.maxOfOrNull { it.level } ?: 0

    fun item(key: ItemKey): PathItem? = byKey[key]
    fun level(level: Int): List<PathItem> = byLevel[level].orEmpty()
    fun prerequisitesOf(key: ItemKey): List<ItemKey> = prereqs[key].orEmpty()
    fun kanjiInLevel(level: Int): List<PathItem> = level(level).filter { it.type == ItemType.Kanji }
    fun wordsInLevel(level: Int, includeExtra: Boolean = false): List<PathItem> =
        level(level).filter { it.type == ItemType.Word && (includeExtra || !it.extraTrack) }
}

/** What the learner has done so far, as far as unlocking is concerned. */
data class ProgressSnapshot(
    val currentLevel: Int,
    /** Items that already have a card (unlocked at some point). */
    val unlocked: Set<ItemKey>,
    /** Items that count as passed (Sprout reached, or proven in an exam). */
    val passed: Set<ItemKey>,
    val extraVocabulary: Boolean,
    /** Off: components get no cards and don't hold back the kanji built from them. */
    val learnComponents: Boolean = true,
)

/**
 * Unlock rules: an item unlocks when its level has been reached and all of its prerequisites
 * have passed; the learner levels up when [levelUpShare] of the current level's kanji passed.
 */
class Progression(private val path: LearningPath, private val levelUpShare: Double = 0.9) {

    /** The level the learner is on after applying any level-ups the passed items allow. */
    fun levelAfterLevelUps(current: Int, passed: Set<ItemKey>, skippedLevels: Set<Int>): Int {
        var level = current.coerceAtLeast(1)
        while (level < path.levelCount && (level in skippedLevels || levelComplete(level, passed))) level++
        return level
    }

    fun levelComplete(level: Int, passed: Set<ItemKey>): Boolean {
        val kanji = path.kanjiInLevel(level)
        if (kanji.isEmpty()) return true
        return kanji.count { it.key in passed } >= kotlin.math.ceil(kanji.size * levelUpShare).toInt()
    }

    /** Items that should get a card now. */
    fun newlyUnlocked(progress: ProgressSnapshot): List<PathItem> =
        path.items.filter { item ->
            item.level <= progress.currentLevel &&
                item.key !in progress.unlocked &&
                (!item.extraTrack || progress.extraVocabulary) &&
                (progress.learnComponents || item.type != ItemType.Component) &&
                path.prerequisitesOf(item.key).all {
                    it in progress.passed || path.item(it) == null || (!progress.learnComponents && it.type == ItemType.Component)
                }
        }

    fun levelProgress(level: Int, passed: Set<ItemKey>): LevelProgress {
        val kanji = path.kanjiInLevel(level)
        return LevelProgress(level, kanji.count { it.key in passed }, kanji.size, kotlin.math.ceil(kanji.size * levelUpShare).toInt())
    }
}

data class LevelProgress(val level: Int, val passedKanji: Int, val totalKanji: Int, val neededKanji: Int)
