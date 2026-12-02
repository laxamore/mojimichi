package dev.laxa.mojimichi.core.model

/** What kind of thing an item teaches. Stored as [id] in both databases. */
enum class ItemType(val id: String) {
    Component("component"),
    Kanji("kanji"),
    Word("word");

    companion object {
        fun of(id: String): ItemType = entries.first { it.id == id }
    }
}

/** A card trains one skill of an item. */
enum class Skill(val id: String) {
    Recognition("recognition"),
    Writing("writing");

    companion object {
        fun of(id: String): Skill = entries.first { it.id == id }
    }
}

/** Languages for meanings and for the interface. */
enum class Lang(val code: String) {
    English("en"),
    Indonesian("id");

    companion object {
        fun of(code: String): Lang = entries.firstOrNull { it.code == code } ?: English
    }
}

/**
 * Stable identifier of a study item, shared by the dictionary and the user's progress:
 * `c:<component>`, `k:<kanji>` or `w:<ent_seq>:<written form>`.
 */
data class ItemKey(val raw: String) {
    val type: ItemType
        get() = when (raw[0]) {
            'c' -> ItemType.Component
            'k' -> ItemType.Kanji
            else -> ItemType.Word
        }

    /** Component id, kanji literal, or the word's written form. */
    val text: String
        get() = when (type) {
            ItemType.Word -> raw.substringAfter(':').substringAfter(':')
            else -> raw.substring(2)
        }

    val entSeq: Long?
        get() = if (type == ItemType.Word) raw.substringAfter(':').substringBefore(':').toLongOrNull() else null

    override fun toString(): String = raw

    companion object {
        fun component(id: String) = ItemKey("c:$id")
        fun kanji(literal: String) = ItemKey("k:$literal")
        fun word(entSeq: Long, form: String) = ItemKey("w:$entSeq:$form")
    }
}

/** What the learner is asked in a review. */
enum class QuestionKind { Meaning, Reading }
