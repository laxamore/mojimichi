package dev.laxa.mojimichi.core.answer

import dev.laxa.mojimichi.core.kana.Kana

/** The result of checking a typed answer. */
sealed interface Verdict {
    /** Correct. [exact] is false when a small typo was forgiven. */
    data class Correct(val exact: Boolean, val matched: String) : Verdict

    data object Wrong : Verdict

    /** Not wrong, but not what was asked: the learner is asked again without penalty. */
    data class Shake(val reason: ShakeReason) : Verdict
}

enum class ShakeReason {
    /** A real reading of the kanji, but not the one taught (e.g. kun'yomi when on'yomi is wanted). */
    OtherReading,

    /** A reading typed into the meaning field. */
    KanaInMeaning,

    /** Latin letters left in the reading field. */
    LatinInReading,

    /** The answer to another word written the same way (空 から when 空 そら is asked). */
    OtherWord,

    /** Nothing typed. */
    Empty,
}

/** What the learner must answer for one question. */
data class MeaningAnswers(
    val accepted: List<String>,
    /** Meanings of other items that a near-miss must not be confused with. */
    val blocked: List<String> = emptyList(),
    /** Meanings of another word written the same way: they shake instead of failing. */
    val twin: List<String> = emptyList(),
)

data class ReadingAnswers(
    /** Readings that count as correct, in hiragana. */
    val accepted: List<String>,
    /** Other valid readings that shake instead of failing (kanji only). */
    val alternatives: List<String> = emptyList(),
    /** Readings of another word written the same way: they shake instead of failing. */
    val twin: List<String> = emptyList(),
)

object AnswerChecker {
    private val parenthesised = Regex("\\([^)]*\\)|（[^）]*）")
    private val punctuation = Regex("[^\\p{L}\\p{N} ]")
    private val spaces = Regex("\\s+")

    private val leadingMarker = Regex("^(to|a|an|the|yang) ")

    fun normalizeMeaning(text: String): String {
        var s = Kana.normalizeWidth(text).lowercase()
        s = s.replace(parenthesised, " ")
        s = s.replace('-', ' ').replace(punctuation, "")
        s = s.replace(spaces, " ").trim()
        // Drop a single leading article / infinitive marker ("to eat" == "eat", "yang lalu" == "lalu").
        val stripped = s.replace(leadingMarker, "")
        return stripped.ifBlank { s }
    }

    /**
     * The ways a meaning may be typed: without its parenthesised note or with the note's words
     * ("pergi (ke suatu tempat)"), and, for Indonesian, with or without the "-nya" suffix
     * ("sebelumnya" == "sebelum").
     */
    fun meaningForms(text: String): Set<String> {
        val base = listOf(normalizeMeaning(text), normalizeMeaning(text.replace('(', ' ').replace(')', ' ').replace('（', ' ').replace('）', ' ')))
        return (base + base.mapNotNull(::withoutNya)).filter { it.isNotEmpty() }.toSet()
    }

    private fun withoutNya(s: String): String? = if (s.endsWith("nya") && s.length - 3 >= 4) s.dropLast(3) else null

    fun checkMeaning(input: String, answers: MeaningAnswers, allowTypos: Boolean = true): Verdict {
        val given = normalizeMeaning(input)
        if (given.isEmpty()) return Verdict.Shake(ShakeReason.Empty)
        if (Kana.hasJapanese(input)) return Verdict.Shake(ShakeReason.KanaInMeaning)
        val givenForms = meaningForms(input)

        val accepted = answers.accepted.flatMap { a -> meaningForms(a).map { a to it } }
        accepted.firstOrNull { it.second in givenForms }?.let { return Verdict.Correct(true, it.first) }
        if (answers.twin.any { t -> meaningForms(t).any { it in givenForms } }) return Verdict.Shake(ShakeReason.OtherWord)
        if (!allowTypos) return Verdict.Wrong

        val best = accepted.minByOrNull { distance(given, it.second) } ?: return Verdict.Wrong
        val d = distance(given, best.second)
        if (d > tolerance(best.second.length)) return Verdict.Wrong
        // A near-miss that is at least as close to a different item's meaning is not accepted.
        val blocked = answers.blocked.map(::normalizeMeaning)
        if (blocked.any { it == given || distance(given, it) <= d }) return Verdict.Wrong
        return Verdict.Correct(false, best.first)
    }

    fun checkReading(input: String, answers: ReadingAnswers): Verdict {
        val given = Kana.toHiragana(Kana.normalizeWidth(input).trim().replace(" ", ""))
        if (given.isEmpty()) return Verdict.Shake(ShakeReason.Empty)
        if (given.any { it in 'a'..'z' || it in 'A'..'Z' }) return Verdict.Shake(ShakeReason.LatinInReading)
        val accepted = answers.accepted.map(::normalizeReading)
        accepted.firstOrNull { it == given }?.let { return Verdict.Correct(true, it) }
        if (answers.alternatives.map(::normalizeReading).any { it == given }) return Verdict.Shake(ShakeReason.OtherReading)
        if (answers.twin.map(::normalizeReading).any { it == given }) return Verdict.Shake(ShakeReason.OtherWord)
        return Verdict.Wrong
    }

    /** "い.きる" -> "いきる", "-がわ" -> "がわ", katakana -> hiragana. */
    fun normalizeReading(reading: String): String = Kana.toHiragana(reading.replace(".", "").replace("-", "").trim())

    /** Allowed edits for an answer of [length] characters. */
    fun tolerance(length: Int): Int = when {
        length <= 3 -> 0
        length <= 6 -> 1
        else -> 2
    }

    /** Damerau-Levenshtein distance (optimal string alignment). */
    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
                }
            }
        }
        return d[a.length][b.length]
    }
}
