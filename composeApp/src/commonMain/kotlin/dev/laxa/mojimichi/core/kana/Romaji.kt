package dev.laxa.mojimichi.core.kana

/**
 * Romaji to hiragana, for typing readings on a keyboard without a Japanese input method.
 *
 * [convert] is used as the user types: complete syllables become kana while an unfinished
 * one ("k", "ky", a single "n") stays as romaji until the next key decides it.
 */
object Romaji {
    private val table: Map<String, String> = buildMap {
        val basic = mapOf(
            "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お",
            "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
            "sa" to "さ", "si" to "し", "shi" to "し", "su" to "す", "se" to "せ", "so" to "そ",
            "ta" to "た", "ti" to "ち", "chi" to "ち", "tu" to "つ", "tsu" to "つ", "te" to "て", "to" to "と",
            "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
            "ha" to "は", "hi" to "ひ", "hu" to "ふ", "fu" to "ふ", "he" to "へ", "ho" to "ほ",
            "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
            "ya" to "や", "yu" to "ゆ", "yo" to "よ",
            "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
            "la" to "ら", "li" to "り", "lu" to "る", "le" to "れ", "lo" to "ろ",
            "wa" to "わ", "wi" to "うぃ", "we" to "うぇ", "wo" to "を",
            "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
            "za" to "ざ", "zi" to "じ", "ji" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
            "da" to "だ", "di" to "ぢ", "du" to "づ", "dzu" to "づ", "de" to "で", "do" to "ど",
            "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
            "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
            "va" to "ゔぁ", "vi" to "ゔぃ", "vu" to "ゔ", "ve" to "ゔぇ", "vo" to "ゔぉ",
            "fa" to "ふぁ", "fi" to "ふぃ", "fe" to "ふぇ", "fo" to "ふぉ",
            "she" to "しぇ", "che" to "ちぇ", "je" to "じぇ",
            "ti'" to "てぃ", "thi" to "てぃ", "dhi" to "でぃ", "twu" to "とぅ",
            "nn" to "ん", "n'" to "ん", "xn" to "ん",
            "xa" to "ぁ", "xi" to "ぃ", "xu" to "ぅ", "xe" to "ぇ", "xo" to "ぉ",
            "la_" to "ぁ", "xya" to "ゃ", "xyu" to "ゅ", "xyo" to "ょ",
            "lya" to "ゃ", "lyu" to "ゅ", "lyo" to "ょ", "xtu" to "っ", "ltu" to "っ", "xtsu" to "っ",
            "xwa" to "ゎ", "xka" to "ゕ", "xke" to "ゖ",
            "-" to "ー",
        )
        putAll(basic)
        // Palatalised syllables: kya, sha, cha, ja ...
        val yRows = mapOf(
            "k" to "き", "g" to "ぎ", "n" to "に", "h" to "ひ", "b" to "び", "p" to "ぴ",
            "m" to "み", "r" to "り", "s" to "し", "z" to "じ", "t" to "ち", "d" to "ぢ", "c" to "ち",
        )
        for ((c, base) in yRows) {
            put("${c}ya", base + "ゃ")
            put("${c}yu", base + "ゅ")
            put("${c}yo", base + "ょ")
            put("${c}ye", base + "ぇ")
        }
        for ((prefix, base) in listOf("sh" to "し", "ch" to "ち", "j" to "じ")) {
            put("${prefix}a", base + "ゃ")
            put("${prefix}u", base + "ゅ")
            put("${prefix}o", base + "ょ")
        }
        put("jya", "じゃ"); put("jyu", "じゅ"); put("jyo", "じょ")
        put("tsa", "つぁ")
    }

    private val maxKey = table.keys.maxOf { it.length }
    private val consonants = "bcdfghjklmpqrstvwxyz".toSet()

    /**
     * Converts as much of [input] as can be decided; returns the converted text with any
     * trailing incomplete romaji left as-is. Non-romaji characters pass through unchanged.
     */
    fun convert(input: String, final: Boolean = false): String {
        val src = input.lowercase()
        val out = StringBuilder()
        var i = 0
        while (i < src.length) {
            val c = src[i]
            // Small tsu: a doubled consonant (except n) such as "kk", "tch".
            if (c in consonants && c != 'n' && i + 1 < src.length &&
                (src[i + 1] == c || (c == 't' && src[i + 1] == 'c'))
            ) {
                out.append('っ')
                i++
                continue
            }
            // "n" before a consonant (other than y / n) or at the end of final input is ん.
            if (c == 'n' && i + 1 < src.length && src[i + 1] in consonants && src[i + 1] != 'y' && src[i + 1] != 'n') {
                out.append('ん')
                i++
                continue
            }
            var matched = false
            for (len in minOf(maxKey, src.length - i) downTo 1) {
                val chunk = src.substring(i, i + len)
                val kana = table[chunk]
                if (kana != null) {
                    out.append(kana)
                    i += len
                    matched = true
                    break
                }
            }
            if (matched) continue
            if (c in consonants || c == 'n') {
                val rest = src.substring(i)
                if (!final && table.keys.any { it.startsWith(rest) }) {
                    out.append(rest)
                    break
                }
                if (final && rest == "n") {
                    out.append('ん')
                    break
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /** Whether [text] still contains unconverted Latin letters. */
    fun hasLatin(text: String) = text.any { it in 'a'..'z' || it in 'A'..'Z' }
}
