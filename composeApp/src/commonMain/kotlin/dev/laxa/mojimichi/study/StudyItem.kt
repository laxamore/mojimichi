package dev.laxa.mojimichi.study

import dev.laxa.mojimichi.core.answer.AnswerChecker
import dev.laxa.mojimichi.core.answer.MeaningAnswers
import dev.laxa.mojimichi.core.answer.ReadingAnswers
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.session.Prompt
import dev.laxa.mojimichi.data.dict.ComponentInfo
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.dict.ExampleSentence
import dev.laxa.mojimichi.data.dict.FuriganaSegment
import dev.laxa.mojimichi.data.dict.KanjiInfo
import dev.laxa.mojimichi.data.dict.KanjiWord
import dev.laxa.mojimichi.data.dict.WordDetail
import dev.laxa.mojimichi.data.user.StudyRepository

/** Everything shown and asked about one item in lessons and reviews. */
data class StudyItem(
    val key: ItemKey,
    val display: String,
    /** Meanings in the learner's meaning language, as shown. */
    val meanings: List<String>,
    /** True when the shown meanings are unreviewed translations. */
    val meaningsDraft: Boolean,
    val englishMeanings: List<String>,
    val prompt: Prompt,
    /** Kana for text-to-speech, never kanji (the voice would guess the reading). */
    val speechText: String?,
    val readingLabel: String?,
    val readingType: String?,
    val otherReadings: List<String>,
    val components: List<ComponentInfo>,
    val kanjiParts: List<KanjiInfo>,
    val exampleWords: List<KanjiWord>,
    val kanjiUsingComponent: List<KanjiInfo>,
    val word: WordDetail?,
    val furigana: List<FuriganaSegment>?,
    val pitch: String?,
    val sentences: List<ExampleSentence>,
    val mnemonicMeaning: Mnemonic?,
    val mnemonicReading: Mnemonic?,
    val synonyms: List<String>,
    val note: String?,
    /** Another word in the course written the same way, if any: the quiz then gives a cue. */
    val twin: Twin? = null,
) {
    val type: ItemType get() = key.type
}

data class Mnemonic(val text: String, val mine: Boolean, val draft: Boolean)

/**
 * A different word with the same spelling (空 から next to 空 そら), shown by its reading and
 * meaning. [cue] is this item's own meaning that the other word does not share, for the prompt.
 */
data class Twin(val reading: String, val meaning: String, val cue: String)

/** Builds [StudyItem]s from the dictionary and the learner's own content. */
class StudyItemFactory(private val dict: DictionaryRepository, private val study: StudyRepository) {

    suspend fun build(key: ItemKey, lang: Lang, acceptEnglish: Boolean, details: Boolean = true): StudyItem? = when (key.type) {
        ItemType.Component -> component(key, lang, details)
        ItemType.Kanji -> kanji(key, lang, acceptEnglish, details)
        ItemType.Word -> word(key, lang, acceptEnglish, details)
    }

    private suspend fun mnemonics(key: ItemKey, lang: Lang): Pair<Mnemonic?, Mnemonic?> {
        val mine = study.userMnemonics(key, lang)
        val bundled = dict.mnemonics(key, lang)
        fun pick(kind: String) = mine[kind]?.let { Mnemonic(it, mine = true, draft = false) }
            ?: bundled[kind]?.let { Mnemonic(it.first, mine = false, draft = it.second) }
        return pick("meaning") to pick("reading")
    }

    private suspend fun component(key: ItemKey, lang: Lang, details: Boolean): StudyItem? {
        val c = dict.component(key.text) ?: return null
        val synonyms = study.synonyms(key, lang)
        val (mm, _) = mnemonics(key, lang)
        val meanings = listOf(c.name(lang))
        return StudyItem(
            key = key, display = c.glyph, meanings = meanings, meaningsDraft = false, englishMeanings = listOf(c.nameEn),
            prompt = Prompt(key, MeaningAnswers(meanings + synonyms + if (lang != Lang.English) listOf(c.nameEn) else emptyList()), null),
            speechText = null, readingLabel = null, readingType = null, otherReadings = emptyList(),
            components = emptyList(), kanjiParts = emptyList(), exampleWords = emptyList(),
            kanjiUsingComponent = if (details) dict.kanjiUsingComponent(c.id).take(12) else emptyList(),
            word = null, furigana = null, pitch = null, sentences = emptyList(),
            mnemonicMeaning = mm, mnemonicReading = null, synonyms = synonyms, note = study.note(key),
        )
    }

    private suspend fun kanji(key: ItemKey, lang: Lang, acceptEnglish: Boolean, details: Boolean): StudyItem? {
        val k = dict.kanji(key.text) ?: return null
        val translated = lang == Lang.Indonesian && !k.meaningsId.isNullOrEmpty()
        val meanings = k.meaningsIn(lang)
        val synonyms = study.synonyms(key, lang)
        val accepted = meanings + synonyms + if (lang == Lang.Indonesian && (!translated || acceptEnglish)) k.meanings else emptyList()
        val primary = k.primaryReading
        val allReadings = (k.onReadings.map { Kana.toHiragana(it) } + k.kunReadings).map(AnswerChecker::normalizeReading)
        val kunStems = k.kunReadings.map { Kana.toHiragana(it.substringBefore('.').replace("-", "")) }
        val alternatives = (allReadings + kunStems).distinct().filter { it != primary }
        val (mm, mr) = mnemonics(key, lang)
        return StudyItem(
            key = key, display = k.literal, meanings = meanings, meaningsDraft = translated, englishMeanings = k.meanings,
            prompt = Prompt(key, MeaningAnswers(accepted), primary?.let { ReadingAnswers(listOf(it), alternatives) }),
            speechText = primary, readingLabel = primary, readingType = k.primaryReadingType,
            otherReadings = (k.onReadings + k.kunReadings).filter { AnswerChecker.normalizeReading(it) != primary },
            components = if (details) dict.componentsOf(k.literal) else emptyList(),
            kanjiParts = emptyList(),
            exampleWords = if (details) dict.wordsForKanji(k.literal, 8, lang) else emptyList(),
            kanjiUsingComponent = emptyList(), word = null, furigana = null, pitch = null, sentences = emptyList(),
            mnemonicMeaning = mm, mnemonicReading = mr, synonyms = synonyms, note = study.note(key),
        )
    }

    private suspend fun word(key: ItemKey, lang: Lang, acceptEnglish: Boolean, details: Boolean, withTwin: Boolean = true): StudyItem? {
        val entSeq = key.entSeq ?: return null
        val w = dict.word(entSeq) ?: return null
        val form = key.text
        val isKanaForm = w.forms.none { it.text == form }
        val readings = w.readings
            .filter { if (isKanaForm) it.text == form || Kana.toHiragana(it.text) == Kana.toHiragana(form) else it.appliesToForm(form) }
            .filter { r -> r.tags.none { it in setOf("ok", "ik", "rk", "sk") } }
            .ifEmpty { w.readingsFor(form) }
        val senses = w.senses.filter { s -> "*" in s.appliesToForms || form in s.appliesToForms || s.appliesToForms.isEmpty() }
            .ifEmpty { w.senses }
        val english = senses.flatMap { it.glosses }
        val translatedSenses = senses.mapNotNull { it.translated }.flatten()
        val translated = lang == Lang.Indonesian && translatedSenses.isNotEmpty()
        val verified = senses.all { it.translated == null || it.translationVerified }
        val meanings = if (translated) translatedSenses else english
        val synonyms = study.synonyms(key, lang)
        val accepted = meanings + synonyms + if (lang == Lang.Indonesian && (!translated || acceptEnglish)) english else emptyList()
        val reading = readings.first()
        val (mm, mr) = mnemonics(key, lang)
        // A word spelled like another course word: that word's answers shake instead of failing.
        val twin = if (withTwin) dict.twinsOf(key).firstNotNullOfOrNull { word(it, lang, acceptEnglish, details = false, withTwin = false) } else null
        val readingAnswers = readings.map { Kana.toHiragana(it.text) }.distinct()
        val twinMeanings = twin?.prompt?.meanings?.accepted.orEmpty().filter { m ->
            accepted.none { AnswerChecker.normalizeMeaning(it) == AnswerChecker.normalizeMeaning(m) }
        }
        val twinReadings = twin?.prompt?.readings?.accepted.orEmpty().filter { it !in readingAnswers }
        val kanjiParts = if (details) dict.kanjiMany(Kana.kanjiIn(form)) else emptyList()
        return StudyItem(
            key = key, display = form, meanings = meanings, meaningsDraft = translated && !verified, englishMeanings = english,
            prompt = Prompt(
                key,
                MeaningAnswers(accepted, twin = twinMeanings),
                if (Kana.hasKanji(form)) ReadingAnswers(readingAnswers, twin = twinReadings) else null,
            ),
            speechText = Kana.toHiragana(reading.text), readingLabel = reading.text, readingType = null,
            otherReadings = readings.drop(1).map { it.text },
            components = emptyList(), kanjiParts = kanjiParts, exampleWords = emptyList(), kanjiUsingComponent = emptyList(),
            word = w,
            furigana = if (details && !isKanaForm) dict.furigana(entSeq, form, reading.text) else null,
            pitch = reading.pitch,
            sentences = if (details) dict.sentences(entSeq, 3) else emptyList(),
            mnemonicMeaning = mm, mnemonicReading = mr, synonyms = synonyms, note = study.note(key),
            twin = twin?.let { t ->
                // Each side is named by a meaning the other does not share (人: "seseorang" vs "warga").
                val theirs = t.prompt.meanings.accepted.map(AnswerChecker::normalizeMeaning).toSet()
                val ours = accepted.map(AnswerChecker::normalizeMeaning).toSet()
                val cue = meanings.firstOrNull { AnswerChecker.normalizeMeaning(it) !in theirs } ?: meanings.first()
                val theirMeaning = t.meanings.firstOrNull { AnswerChecker.normalizeMeaning(it) !in ours } ?: t.meanings.first()
                Twin(t.readingLabel ?: t.display, theirMeaning, cue)
            },
        )
    }
}
