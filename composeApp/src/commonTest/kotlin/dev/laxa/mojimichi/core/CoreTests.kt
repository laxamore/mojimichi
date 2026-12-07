package dev.laxa.mojimichi.core

import dev.laxa.mojimichi.core.answer.AnswerChecker
import dev.laxa.mojimichi.core.answer.MeaningAnswers
import dev.laxa.mojimichi.core.answer.ReadingAnswers
import dev.laxa.mojimichi.core.answer.ShakeReason
import dev.laxa.mojimichi.core.answer.Verdict
import dev.laxa.mojimichi.core.deinflect.Conjugator
import dev.laxa.mojimichi.core.deinflect.Deinflector
import dev.laxa.mojimichi.core.deinflect.FormLabel
import dev.laxa.mojimichi.core.deinflect.Inflection
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.core.kana.Romaji
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.ui.components.ReportSubject
import dev.laxa.mojimichi.ui.components.ReportTopic
import dev.laxa.mojimichi.ui.components.issueUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RomajiTest {
    @Test fun basicSyllables() { assertEquals("たべる", Romaji.convert("taberu")) }
    @Test fun palatalised() { assertEquals("きょうしゃちゃじゃ", Romaji.convert("kyoushachaja")) }
    @Test fun smallTsu() { assertEquals("がっこう", Romaji.convert("gakkou")) }
    @Test fun smallTsuBeforeCh() { assertEquals("まっちゃ", Romaji.convert("matcha")) }
    @Test fun nBeforeConsonant() { assertEquals("こんばんは", Romaji.convert("konbanha")) }
    @Test fun doubleN() { assertEquals("こんにちは", Romaji.convert("konnnichiha")) }
    @Test fun nApostrophe() { assertEquals("きんえん", Romaji.convert("kin'en", final = true)) }
    @Test fun pendingN() { assertEquals("ほn", Romaji.convert("hon")) }
    @Test fun finalN() { assertEquals("ほん", Romaji.convert("hon", final = true)) }
    @Test fun pendingConsonantKeptWhileTyping() { assertEquals("たk", Romaji.convert("tak")) }
    @Test fun longVowelMark() { assertEquals("らーめん", Romaji.convert("ra-menn")) }
    @Test fun alternativeSpellings() { assertEquals("しちつふじ", Romaji.convert("sitituhuzi")) }
    @Test fun alreadyKanaUnchanged() { assertEquals("ひらがな", Romaji.convert("ひらがな")) }
}

class KanaTest {
    @Test fun katakanaToHiragana() { assertEquals("がっこう", Kana.toHiragana("ガッコウ")) }
    @Test fun kanjiDetection() {
        assertTrue(Kana.hasKanji("食べる"))
        assertFalse(Kana.hasKanji("たべる"))
        assertEquals(listOf("学", "生"), Kana.kanjiIn("学生々"))
    }
    @Test fun fullWidthFolding() { assertEquals("abc 1", Kana.normalizeWidth("ａｂｃ　１")) }
}

class AnswerCheckerTest {
    private val eat = MeaningAnswers(listOf("to eat", "to live on (e.g. a salary)"))

    @Test fun exactMeaning() { assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("eat", eat)) }
    @Test fun infinitiveMarkerIgnored() { assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("To Eat", eat)) }
    @Test fun parenthesesIgnored() { assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("live on", eat)) }

    @Test fun parenthesisedNoteMayBeTyped() {
        assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("pergi ke suatu tempat", MeaningAnswers(listOf("pergi (ke suatu tempat)"))))
    }

    @Test fun indonesianNyaSuffixIgnored() {
        val saki = MeaningAnswers(listOf("lebih dulu", "sebelumnya", "lalu"))
        assertEquals(Verdict.Correct(true, "sebelumnya"), AnswerChecker.checkMeaning("sebelum", saki))
        assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("depannya", MeaningAnswers(listOf("depan"))))
        // Short words that merely end in "nya" keep their ending.
        assertEquals(Verdict.Wrong, AnswerChecker.checkMeaning("ta", MeaningAnswers(listOf("tanya"))))
    }

    @Test fun indonesianYangIgnored() {
        assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("lalu", MeaningAnswers(listOf("yang lalu"))))
    }

    @Test fun shortAnswersNeedExactMatch() {
        assertEquals(Verdict.Wrong, AnswerChecker.checkMeaning("eet", eat))
    }

    @Test fun typoForgivenOnLongerAnswers() {
        val v = AnswerChecker.checkMeaning("studnet", MeaningAnswers(listOf("student")))
        assertIs<Verdict.Correct>(v)
        assertFalse(v.exact)
    }

    @Test fun nearMissOfAnotherItemIsRejected() {
        val v = AnswerChecker.checkMeaning("strait", MeaningAnswers(listOf("straight"), blocked = listOf("strait")))
        assertEquals(Verdict.Wrong, v)
    }

    @Test fun kanaInMeaningShakes() {
        assertEquals(Verdict.Shake(ShakeReason.KanaInMeaning), AnswerChecker.checkMeaning("たべる", eat))
    }

    @Test fun emptyShakes() { assertEquals(Verdict.Shake(ShakeReason.Empty), AnswerChecker.checkMeaning("  ", eat)) }

    @Test fun readingExact() { assertIs<Verdict.Correct>(AnswerChecker.checkReading("せい", ReadingAnswers(listOf("せい")))) }
    @Test fun readingKatakanaAccepted() { assertIs<Verdict.Correct>(AnswerChecker.checkReading("セイ", ReadingAnswers(listOf("せい")))) }

    @Test fun otherValidReadingShakes() {
        val v = AnswerChecker.checkReading("しょう", ReadingAnswers(listOf("せい"), alternatives = listOf("しょう", "いきる")))
        assertEquals(Verdict.Shake(ShakeReason.OtherReading), v)
    }

    @Test fun reportLinkIsPrefilledAndEncoded() {
        val url = issueUrl("owner/mojimichi", ReportSubject("空", "w:1245280:空"), ReportTopic.Translation, "should be 'langit' & not 'udara'", "app id, meanings id", "1.0.0")
        assertTrue(url.startsWith("https://github.com/owner/mojimichi/issues/new?title=Translation%3A%20%E7%A9%BA&body="))
        val body = url.substringAfter("&body=")
        assertTrue("%60w%3A1245280%3A%E7%A9%BA%60" in body)
        assertTrue("%26%20not" in body)
        assertTrue(' ' !in url && '&' !in body)
    }

    @Test fun sameSpellingWordShakes() {
        // 空 そら "sky" is asked; から "empty" is the other 空 in the course.
        val r = ReadingAnswers(listOf("そら"), twin = listOf("から"))
        assertEquals(Verdict.Shake(ShakeReason.OtherWord), AnswerChecker.checkReading("から", r))
        assertIs<Verdict.Correct>(AnswerChecker.checkReading("そら", r))
        val m = MeaningAnswers(listOf("sky"), twin = listOf("emptiness", "empty"))
        assertEquals(Verdict.Shake(ShakeReason.OtherWord), AnswerChecker.checkMeaning("empty", m))
        assertEquals(Verdict.Wrong, AnswerChecker.checkMeaning("water", m))
    }

    @Test fun wrongReading() { assertEquals(Verdict.Wrong, AnswerChecker.checkReading("がく", ReadingAnswers(listOf("せい")))) }
    @Test fun latinInReadingShakes() { assertEquals(Verdict.Shake(ShakeReason.LatinInReading), AnswerChecker.checkReading("sei", ReadingAnswers(listOf("せい")))) }
    @Test fun kunReadingNormalised() { assertEquals("いきる", AnswerChecker.normalizeReading("い.きる")) }
    @Test fun distanceTransposition() { assertEquals(1, AnswerChecker.distance("studnet", "student")) }
}

class DeinflectorTest {
    private fun candidates(word: String) = Deinflector.deinflect(word)

    private fun assertDeinflects(word: String, expected: String, pos: List<String>, vararg reasons: Inflection) {
        val match = candidates(word).firstOrNull { it.text == expected && it.matches(pos) }
        assertTrue(match != null, "$word should deinflect to $expected; got ${candidates(word).map { it.text }}")
        if (reasons.isNotEmpty()) assertEquals(reasons.toList(), match.reasons)
    }

    @Test fun ichidanNegativePast() = assertDeinflects("食べなかった", "食べる", listOf("v1"), Inflection.Negative, Inflection.Past)
    @Test fun godanTe() = assertDeinflects("書いて", "書く", listOf("v5k"), Inflection.Te)
    @Test fun godanPolite() = assertDeinflects("飲みます", "飲む", listOf("v5m"), Inflection.Polite)
    @Test fun godanPassive() = assertDeinflects("読まれた", "読む", listOf("v5m"))
    @Test fun causativePassiveChain() = assertDeinflects("食べさせられなかった", "食べる", listOf("v1"))
    @Test fun adjectivePast() = assertDeinflects("高かった", "高い", listOf("adj-i"), Inflection.Past)
    @Test fun adjectiveNegative() = assertDeinflects("高くない", "高い", listOf("adj-i"))
    @Test fun ikuIrregular() = assertDeinflects("行った", "行く", listOf("v5k-s"))
    @Test fun suru() = assertDeinflects("しました", "する", listOf("vs-i"))
    @Test fun suruNoun() = assertDeinflects("勉強した", "勉強", listOf("n", "vs"))
    @Test fun kuruKana() = assertDeinflects("こなかった", "くる", listOf("vk"))
    @Test fun want() = assertDeinflects("行きたい", "行く", listOf("v5k-s"), Inflection.Want)
    @Test fun progressive() = assertDeinflects("待っている", "待つ", listOf("v5t"))
    @Test fun potentialGodan() = assertDeinflects("話せる", "話す", listOf("v5s"), Inflection.Potential)

    @Test fun posMismatchRejected() {
        // 書いて deinflects to 書く only as a godan く verb, never as an ichidan verb.
        assertFalse(candidates("書いて").any { it.text == "書く" && it.matches(listOf("v1")) })
    }

    @Test fun originalKept() { assertEquals("見る", candidates("見る").first().text) }
}

class ConjugatorTest {
    private fun form(word: String, pos: List<String>, label: FormLabel) = Conjugator.conjugate(word, pos).first { it.label == label }

    @Test fun godanK() {
        assertEquals("書かない", form("書く", listOf("v5k"), FormLabel.Negative).plain)
        assertEquals("書いた", form("書く", listOf("v5k"), FormLabel.Past).plain)
        assertEquals("書きます", form("書く", listOf("v5k"), FormLabel.Dictionary).polite)
    }

    @Test fun iku() { assertEquals("行って", form("行く", listOf("v5k-s"), FormLabel.Te).plain) }
    @Test fun ichidan() { assertEquals("食べられる", form("食べる", listOf("v1"), FormLabel.Potential).plain) }
    @Test fun suru() { assertEquals("勉強した", Conjugator.conjugate("勉強する", listOf("vs-i")).first { it.label == FormLabel.Past }.plain) }
    @Test fun aru() { assertEquals("ない", form("ある", listOf("v5r-i"), FormLabel.Negative).plain) }
    @Test fun ii() { assertEquals("よかった", form("いい", listOf("adj-ix"), FormLabel.Past).plain) }
    @Test fun nonConjugating() { assertTrue(Conjugator.conjugate("本", listOf("n")).isEmpty()) }

    @Test fun roundTripThroughDeinflector() {
        for (c in Conjugator.conjugate("飲む", listOf("v5m")).filter { it.label != FormLabel.Dictionary }) {
            assertTrue(Deinflector.deinflect(c.plain).any { it.text == "飲む" && it.matches(listOf("v5m")) }, "${c.plain} should lead back to 飲む")
        }
    }
}

class ItemKeyTest {
    @Test fun word() {
        val k = ItemKey.word(1206900, "学生")
        assertEquals(ItemType.Word, k.type)
        assertEquals("学生", k.text)
        assertEquals(1206900L, k.entSeq)
    }

    @Test fun kanjiAndComponent() {
        assertEquals(ItemType.Kanji, ItemKey.kanji("生").type)
        assertEquals("汁", ItemKey.component("汁").text)
    }
}

class SettingsMigrationTest {
    private fun parse(m: Map<String, String>) = dev.laxa.mojimichi.data.user.SettingsRepository.parse(m)

    @Test fun oldDefaultLimitsBecomeTheNewDefaults() {
        val s = parse(mapOf("daily_new_limit" to "15", "apprentice_limit" to "100"))
        assertEquals(dev.laxa.mojimichi.data.user.AppSettings.NO_LIMIT, s.dailyNewLimit)
        assertEquals(150, s.seedLimit)
    }

    @Test fun chosenLimitsAreKept() {
        val s = parse(mapOf("daily_new_limit" to "20", "apprentice_limit" to "75"))
        assertEquals(20, s.dailyNewLimit)
        assertEquals(75, s.seedLimit)
        val again = parse(dev.laxa.mojimichi.data.user.SettingsRepository.serialize(s.copy(dailyNewLimit = 15, seedLimit = 100)))
        assertEquals(15, again.dailyNewLimit)
        assertEquals(100, again.seedLimit)
    }
}
