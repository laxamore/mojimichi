package dev.laxa.mojimichi.core.kana

/** Kana and kanji character helpers. */
object Kana {
    private const val KATA_START = 0x30A1
    private const val KATA_END = 0x30F6
    private const val OFFSET = 0x60

    fun toHiragana(text: String): String = buildString(text.length) {
        for (c in text) append(if (c.code in KATA_START..KATA_END) (c.code - OFFSET).toChar() else c)
    }

    fun toKatakana(text: String): String = buildString(text.length) {
        for (c in text) append(if (c.code in (KATA_START - OFFSET)..(KATA_END - OFFSET)) (c.code + OFFSET).toChar() else c)
    }

    fun isHiragana(c: Char) = c.code in 0x3041..0x309F
    fun isKatakana(c: Char) = c.code in 0x30A0..0x30FF
    fun isKana(c: Char) = isHiragana(c) || isKatakana(c) || c == 'ー'

    fun isKanji(c: Char) = c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF || c == '々'

    fun hasKanji(text: String) = text.any(::isKanji)
    fun isAllKana(text: String) = text.isNotEmpty() && text.all(::isKana)
    fun hasJapanese(text: String) = text.any { isKana(it) || isKanji(it) }

    fun kanjiIn(text: String): List<String> = text.filter { isKanji(it) && it != '々' }.map(Char::toString).distinct()

    /** Folds full-width ASCII to half-width and normalises the long vowel mark. */
    fun normalizeWidth(text: String): String = buildString(text.length) {
        for (c in text) {
            append(
                when (c.code) {
                    in 0xFF01..0xFF5E -> (c.code - 0xFEE0).toChar()
                    0x3000 -> ' '
                    else -> c
                },
            )
        }
    }
}
