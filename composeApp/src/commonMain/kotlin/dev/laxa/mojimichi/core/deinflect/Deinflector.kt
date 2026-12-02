package dev.laxa.mojimichi.core.deinflect

/** Grammatical changes that deinflection can undo; shown as "食べなかった ← 食べる (negative, past)". */
enum class Inflection {
    Negative, Past, Te, Polite, PolitePast, PoliteNegative, PoliteNegativePast, PoliteVolitional,
    Potential, Passive, Causative, CausativePassive, Volitional, Imperative, Provisional, Conditional,
    Want, Zu, NegativeTe, Progressive, Adverb, Noun, TooMuch, Seems,
}

/** Word classes as bit flags. A deinflected candidate must match one of the dictionary's POS tags. */
object WordClass {
    const val V1 = 1
    const val V5 = 2
    const val VK = 4
    const val VS = 8
    const val ADJ_I = 16
    const val VS_NOUN = 32
    const val ANY = 0xFF
}

data class Deinflection(val text: String, val wordClass: Int, val reasons: List<Inflection>) {
    /** Whether a dictionary entry with these JMdict part-of-speech tags fits this candidate. */
    fun matches(pos: Collection<String>): Boolean {
        if (reasons.isEmpty()) return true
        val wc = wordClass
        if (wc and WordClass.V1 != 0 && pos.any { it == "v1" || it == "v1-s" }) return true
        if (wc and WordClass.V5 != 0 && pos.any { it in godanTagsFor(text) }) return true
        if (wc and WordClass.VK != 0 && "vk" in pos) return true
        if (wc and WordClass.VS != 0 && pos.any { it == "vs-i" || it == "vs-s" }) return true
        if (wc and WordClass.VS_NOUN != 0 && "vs" in pos) return true
        if (wc and WordClass.ADJ_I != 0 && pos.any { it == "adj-i" || it == "adj-ix" }) return true
        return false
    }

    private fun godanTagsFor(word: String): Set<String> = when (word.lastOrNull()) {
        'う' -> setOf("v5u", "v5u-s")
        'く' -> setOf("v5k", "v5k-s")
        'ぐ' -> setOf("v5g")
        'す' -> setOf("v5s")
        'つ' -> setOf("v5t")
        'ぬ' -> setOf("v5n")
        'ぶ' -> setOf("v5b")
        'む' -> setOf("v5m")
        'る' -> setOf("v5r", "v5r-i", "v5aru")
        else -> emptySet()
    }
}

/**
 * Turns conjugated Japanese back into candidate dictionary forms by repeatedly stripping
 * inflection endings (食べさせられなかった → 食べさせられない → 食べさせられる → 食べさせる → 食べる).
 * Candidates are hypotheses; the caller keeps those whose dictionary POS [Deinflection.matches].
 */
object Deinflector {
    private data class Rule(val from: String, val to: String, val inClass: Int, val outClass: Int, val reason: Inflection)

    private val rules: List<Rule> by lazy { buildRules() }
    private val rulesByLength by lazy { rules.groupBy { it.from.length }.toSortedMap(reverseOrder()) }

    fun deinflect(word: String): List<Deinflection> {
        val results = mutableListOf(Deinflection(word, WordClass.ANY, emptyList()))
        val seen = mutableMapOf(word to 0)
        var i = 0
        while (i < results.size && results.size < 200) {
            val current = results[i++]
            for ((len, group) in rulesByLength) {
                if (len > current.text.length) continue
                val ending = current.text.takeLast(len)
                for (rule in group) {
                    if (rule.from != ending || current.wordClass and rule.inClass == 0) continue
                    val text = current.text.dropLast(len) + rule.to
                    if (text.isEmpty()) continue
                    val key = text + rule.outClass
                    if (seen.containsKey(key)) continue
                    seen[key] = results.size
                    results += Deinflection(text, rule.outClass, listOf(rule.reason) + current.reasons)
                }
            }
        }
        // する verbs whose stem is a noun: 勉強する -> 勉強 (POS "vs").
        results.filter { it.wordClass and WordClass.VS != 0 && it.text.endsWith("する") && it.text.length > 2 }
            .forEach { results += Deinflection(it.text.dropLast(2), WordClass.VS_NOUN, it.reasons) }
        return results
    }

    private fun buildRules(): List<Rule> = buildList {
        val any = WordClass.ANY
        val v1 = WordClass.V1
        val v5 = WordClass.V5
        val adj = WordClass.ADJ_I
        val vk = WordClass.VK
        val vs = WordClass.VS
        fun r(from: String, to: String, inClass: Int, outClass: Int, reason: Inflection) = add(Rule(from, to, inClass, outClass, reason))

        // い-adjectives
        r("かった", "い", any, adj, Inflection.Past)
        r("くて", "い", any, adj, Inflection.Te)
        r("く", "い", any, adj, Inflection.Adverb)
        r("くない", "い", adj, adj, Inflection.Negative)
        r("ければ", "い", any, adj, Inflection.Provisional)
        r("かったら", "い", any, adj, Inflection.Conditional)
        r("かろう", "い", any, adj, Inflection.Volitional)
        r("さ", "い", any, adj, Inflection.Noun)
        r("そう", "い", any, adj, Inflection.Seems)
        r("すぎる", "い", v1, adj, Inflection.TooMuch)

        // Ichidan verbs (and the verb-like endings られる, させる ...)
        val ichidan = listOf(
            Triple("た", any, Inflection.Past), Triple("て", any, Inflection.Te), Triple("ない", adj, Inflection.Negative),
            Triple("ます", any, Inflection.Polite), Triple("ました", any, Inflection.PolitePast),
            Triple("ません", any, Inflection.PoliteNegative), Triple("ませんでした", any, Inflection.PoliteNegativePast),
            Triple("ましょう", any, Inflection.PoliteVolitional), Triple("られる", v1, Inflection.Passive),
            Triple("れる", v1, Inflection.Potential), Triple("させる", v1, Inflection.Causative),
            Triple("させられる", v1, Inflection.CausativePassive), Triple("よう", any, Inflection.Volitional),
            Triple("ろ", any, Inflection.Imperative), Triple("よ", any, Inflection.Imperative),
            Triple("れば", any, Inflection.Provisional), Triple("たら", any, Inflection.Conditional),
            Triple("たい", adj, Inflection.Want), Triple("ず", any, Inflection.Zu),
            Triple("ないで", any, Inflection.NegativeTe), Triple("ている", v1, Inflection.Progressive),
            Triple("てる", v1, Inflection.Progressive),
        )
        for ((ending, inClass, reason) in ichidan) r(ending, "る", inClass, v1, reason)

        // Godan verbs, by final kana
        val u = "うくぐすつぬぶむる"
        val a = "わかがさたなばまら"
        val i = "いきぎしちにびみり"
        val e = "えけげせてねべめれ"
        val o = "おこごそとのぼもろ"
        val te = listOf("って", "いて", "いで", "して", "って", "んで", "んで", "んで", "って")
        val ta = listOf("った", "いた", "いだ", "した", "った", "んだ", "んだ", "んだ", "った")
        for (k in u.indices) {
            val base = u[k].toString()
            r("${a[k]}ない", base, adj, v5, Inflection.Negative)
            r("${a[k]}ないで", base, any, v5, Inflection.NegativeTe)
            r("${a[k]}ず", base, any, v5, Inflection.Zu)
            r("${i[k]}ます", base, any, v5, Inflection.Polite)
            r("${i[k]}ました", base, any, v5, Inflection.PolitePast)
            r("${i[k]}ません", base, any, v5, Inflection.PoliteNegative)
            r("${i[k]}ませんでした", base, any, v5, Inflection.PoliteNegativePast)
            r("${i[k]}ましょう", base, any, v5, Inflection.PoliteVolitional)
            r("${i[k]}たい", base, adj, v5, Inflection.Want)
            r("${e[k]}る", base, v1, v5, Inflection.Potential)
            r("${e[k]}ば", base, any, v5, Inflection.Provisional)
            r("${e[k]}", base, any, v5, Inflection.Imperative)
            r("${o[k]}う", base, any, v5, Inflection.Volitional)
            r("${a[k]}れる", base, v1, v5, Inflection.Passive)
            r("${a[k]}せる", base, v1, v5, Inflection.Causative)
            r("${a[k]}せられる", base, v1, v5, Inflection.CausativePassive)
            if (base != "す") r("${a[k]}される", base, v1, v5, Inflection.CausativePassive)
            r(te[k], base, any, v5, Inflection.Te)
            r(ta[k], base, any, v5, Inflection.Past)
            r("${ta[k]}ら", base, any, v5, Inflection.Conditional)
            r("${te[k]}いる", base, v1, v5, Inflection.Progressive)
            r("${te[k]}る", base, v1, v5, Inflection.Progressive)
        }
        // 行く is irregular in the te/ta forms.
        for (stem in listOf("行", "い")) {
            r("${stem}って", "${stem}く", any, v5, Inflection.Te)
            r("${stem}った", "${stem}く", any, v5, Inflection.Past)
            r("${stem}ったら", "${stem}く", any, v5, Inflection.Conditional)
            r("${stem}っている", "${stem}く", v1, v5, Inflection.Progressive)
        }

        // 来る / くる
        for ((kanji, ki, ko, ku) in listOf(listOf("来", "来", "来", "来"), listOf("", "き", "こ", "く"))) {
            val dict = if (kanji.isEmpty()) "くる" else "来る"
            r("${ki}た", dict, any, vk, Inflection.Past)
            r("${ki}て", dict, any, vk, Inflection.Te)
            r("${ki}たら", dict, any, vk, Inflection.Conditional)
            r("${ki}ます", dict, any, vk, Inflection.Polite)
            r("${ki}ました", dict, any, vk, Inflection.PolitePast)
            r("${ki}ません", dict, any, vk, Inflection.PoliteNegative)
            r("${ki}ませんでした", dict, any, vk, Inflection.PoliteNegativePast)
            r("${ki}たい", dict, adj, vk, Inflection.Want)
            r("${ki}ている", dict, v1, vk, Inflection.Progressive)
            r("${ko}ない", dict, adj, vk, Inflection.Negative)
            r("${ko}られる", dict, v1, vk, Inflection.Passive)
            r("${ko}させる", dict, v1, vk, Inflection.Causative)
            r("${ko}よう", dict, any, vk, Inflection.Volitional)
            r("${ko}い", dict, any, vk, Inflection.Imperative)
            r("${ku}れば", dict, any, vk, Inflection.Provisional)
        }

        // する
        val suru = listOf(
            Triple("した", any, Inflection.Past), Triple("して", any, Inflection.Te), Triple("しない", adj, Inflection.Negative),
            Triple("します", any, Inflection.Polite), Triple("しました", any, Inflection.PolitePast),
            Triple("しません", any, Inflection.PoliteNegative), Triple("しませんでした", any, Inflection.PoliteNegativePast),
            Triple("しましょう", any, Inflection.PoliteVolitional), Triple("される", v1, Inflection.Passive),
            Triple("させる", v1, Inflection.Causative), Triple("させられる", v1, Inflection.CausativePassive),
            Triple("しよう", any, Inflection.Volitional), Triple("しろ", any, Inflection.Imperative),
            Triple("せよ", any, Inflection.Imperative), Triple("すれば", any, Inflection.Provisional),
            Triple("したら", any, Inflection.Conditional), Triple("したい", adj, Inflection.Want),
            Triple("せず", any, Inflection.Zu), Triple("しないで", any, Inflection.NegativeTe),
            Triple("している", v1, Inflection.Progressive), Triple("してる", v1, Inflection.Progressive),
        )
        for ((ending, inClass, reason) in suru) r(ending, "する", inClass, vs, reason)
    }
}
