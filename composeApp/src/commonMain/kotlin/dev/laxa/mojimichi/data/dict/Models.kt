package dev.laxa.mojimichi.data.dict

import dev.laxa.mojimichi.core.deinflect.Inflection
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.Lang

data class KanjiInfo(
    val literal: String,
    val strokes: Int,
    val grade: Int?,
    val kanjiSet: String,
    val jlpt: Int?,
    val freqRank: Int?,
    val meanings: List<String>,
    val meaningsId: List<String>?,
    /** True once a person has reviewed [meaningsId]; until then they show as translated drafts. */
    val meaningsIdVerified: Boolean = false,
    val onReadings: List<String>,
    val kunReadings: List<String>,
    val nanori: List<String>,
    val primaryReading: String?,
    val primaryReadingType: String?,
    val lookalikes: List<String>,
    val hasStrokes: Boolean,
) {
    val key get() = ItemKey.kanji(literal)
    fun meaningsIn(lang: Lang): List<String> = if (lang == Lang.Indonesian && !meaningsId.isNullOrEmpty()) meaningsId else meanings
}

data class ComponentInfo(val id: String, val glyph: String, val nameEn: String, val nameId: String?, val strokes: Int) {
    val key get() = ItemKey.component(id)
    fun name(lang: Lang) = if (lang == Lang.Indonesian && nameId != null) nameId else nameEn
}

data class WordForm(val text: String, val tags: List<String>, val common: Boolean)

data class WordReading(val text: String, val appliesTo: List<String>, val tags: List<String>, val common: Boolean, val pitch: String?) {
    fun appliesToForm(form: String?) = form == null || "*" in appliesTo || form in appliesTo
}

data class WordSense(
    val index: Int,
    val pos: List<String>,
    val misc: List<String>,
    val field: List<String>,
    val dialect: List<String>,
    val info: List<String>,
    val appliesToForms: List<String>,
    val appliesToReadings: List<String>,
    val glosses: List<String>,
    val translated: List<String>?,
    val translationVerified: Boolean,
) {
    fun glossesIn(lang: Lang): List<String> = if (lang == Lang.Indonesian && !translated.isNullOrEmpty()) translated else glosses
}

data class ExampleSentence(val id: Long, val japanese: String, val english: String, val indonesian: String?, val form: String)

data class FuriganaSegment(val text: String, val reading: String?)

data class WordSummary(
    val entSeq: Long,
    val form: String?,
    val reading: String,
    val glosses: List<String>,
    val common: Boolean,
    val jlpt: Int?,
    val priority: Int,
    /** Shown in English because the word has no translation in the meaning language yet. */
    val untranslated: Boolean = false,
) {
    val display get() = form ?: reading
    val key get() = ItemKey.word(entSeq, form ?: reading)
}

data class WordDetail(
    val entSeq: Long,
    val priority: Int,
    val common: Boolean,
    val jlpt: Int?,
    val primaryForm: String?,
    val primaryReading: String,
    val forms: List<WordForm>,
    val readings: List<WordReading>,
    val senses: List<WordSense>,
) {
    val allPos: List<String> get() = senses.flatMap { it.pos }.distinct()
    fun readingsFor(form: String?): List<WordReading> = readings.filter { it.appliesToForm(form) }
}

data class KanjiWord(val reading: String, val form: String, val summary: WordSummary)

data class StrokeData(val index: Int, val type: String, val path: String)

data class WordHit(val summary: WordSummary, val inflections: List<Inflection>, val via: String?)

data class SearchResults(
    val query: String,
    val kanji: List<KanjiInfo>,
    val words: List<WordHit>,
    val converted: String?,
) {
    val isEmpty get() = kanji.isEmpty() && words.isEmpty()
}

data class Attribution(val name: String, val license: String, val url: String, val text: String)

/** Part of a scope that is translated (or written), and the part a person has reviewed. */
data class CoverageShare(val done: Int, val reviewed: Int, val total: Int) {
    val donePercent get() = percent(done)
    val reviewedPercent get() = percent(reviewed)

    // Rounded like docs/COVERAGE.md, so the app and the report agree.
    private fun percent(n: Int) = if (total == 0) 0 else (n * 200 + total) / (2 * total)
}

/**
 * How far one language goes, as computed when the dictionary was built. [meanings] is keyed by
 * scope (course_kanji, course_words, common_words, all_words) and empty for the source language.
 */
data class LanguageCoverage(val lang: String, val meanings: Map<String, CoverageShare>, val mnemonics: CoverageShare?) {
    /** Kanji and words of the course together. */
    val course: CoverageShare?
        get() {
            val k = meanings["course_kanji"] ?: return null
            val w = meanings["course_words"] ?: return null
            return CoverageShare(k.done + w.done, k.reviewed + w.reviewed, k.total + w.total)
        }
}
