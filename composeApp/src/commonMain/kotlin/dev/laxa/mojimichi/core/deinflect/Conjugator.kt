package dev.laxa.mojimichi.core.deinflect

/** One row of a conjugation table. */
data class ConjugatedForm(val form: Inflection?, val label: FormLabel, val plain: String, val polite: String?)

enum class FormLabel { Dictionary, Negative, Past, PastNegative, Te, Potential, Passive, Causative, Volitional, Imperative, Provisional, Conditional, Want, Adverb }

/**
 * Builds conjugation tables for verbs and い-adjectives from their dictionary form and JMdict
 * part-of-speech tags. Returns an empty list for words that don't conjugate.
 */
object Conjugator {
    fun conjugate(word: String, pos: Collection<String>): List<ConjugatedForm> {
        val godan = pos.firstOrNull { it.startsWith("v5") }
        return when {
            pos.any { it == "v1" || it == "v1-s" } -> ichidan(word)
            godan != null -> godan(word, godan)
            "vk" in pos -> kuru(word)
            pos.any { it == "vs-i" || it == "vs-s" } -> suru(word.removeSuffix("する"))
            "adj-ix" in pos -> adjective(word.dropLast(2) + "よい", displayBase = word)
            "adj-i" in pos -> adjective(word, displayBase = word)
            else -> emptyList()
        }
    }

    private fun ichidan(w: String): List<ConjugatedForm> {
        val s = w.dropLast(1)
        return verbTable(
            dict = w, stemI = s, negStem = s, te = "${s}て", ta = "${s}た", potential = "${s}られる", passive = "${s}られる",
            causative = "${s}させる", volitional = "${s}よう", imperative = "${s}ろ", provisional = "${s}れば",
        )
    }

    private fun godan(w: String, tag: String): List<ConjugatedForm> {
        val s = w.dropLast(1)
        val last = w.last()
        val u = "うくぐすつぬぶむる"
        val k = u.indexOf(last).takeIf { it >= 0 } ?: return emptyList()
        val a = "わかがさたなばまら"[k]
        val i = "いきぎしちにびみり"[k]
        val e = "えけげせてねべめれ"[k]
        val o = "おこごそとのぼもろ"[k]
        var te = s + listOf("って", "いて", "いで", "して", "って", "んで", "んで", "んで", "って")[k]
        var ta = s + listOf("った", "いた", "いだ", "した", "った", "んだ", "んだ", "んだ", "った")[k]
        if (tag == "v5k-s") {
            te = s + "って"
            ta = s + "った"
        }
        // ある has the irregular negative ない; くださる etc. have polite stem い.
        val negStem = if (tag == "v5r-i") null else "$s$a"
        val stemI = if (tag == "v5aru") "${s}い" else "$s$i"
        return verbTable(
            dict = w, stemI = stemI, negStem = negStem, te = te, ta = ta, potential = "$s${e}る", passive = "$s${a}れる",
            causative = "$s${a}せる", volitional = "$s${o}う", imperative = if (tag == "v5aru") "${s}い" else "$s$e",
            provisional = "$s${e}ば",
        )
    }

    private fun kuru(w: String): List<ConjugatedForm> {
        val kanji = w.startsWith("来")
        fun f(kana: String, kanjiForm: String) = if (kanji) kanjiForm else kana
        return verbTable(
            dict = w, stemI = f("き", "来"), negStem = f("こ", "来"), te = f("きて", "来て"), ta = f("きた", "来た"),
            potential = f("こられる", "来られる"), passive = f("こられる", "来られる"), causative = f("こさせる", "来させる"),
            volitional = f("こよう", "来よう"), imperative = f("こい", "来い"), provisional = f("くれば", "来れば"),
        )
    }

    private fun suru(stem: String): List<ConjugatedForm> = verbTable(
        dict = "${stem}する", stemI = "${stem}し", negStem = "${stem}し", te = "${stem}して", ta = "${stem}した",
        potential = "${stem}できる", passive = "${stem}される", causative = "${stem}させる", volitional = "${stem}しよう",
        imperative = "${stem}しろ", provisional = "${stem}すれば",
    )

    private fun verbTable(
        dict: String, stemI: String, negStem: String?, te: String, ta: String, potential: String, passive: String,
        causative: String, volitional: String, imperative: String, provisional: String,
    ): List<ConjugatedForm> {
        val negative = if (negStem == null) "ない" else "${negStem}ない"
        val pastNegative = if (negStem == null) "なかった" else "${negStem}なかった"
        return listOf(
            ConjugatedForm(null, FormLabel.Dictionary, dict, "${stemI}ます"),
            ConjugatedForm(Inflection.Negative, FormLabel.Negative, negative, "${stemI}ません"),
            ConjugatedForm(Inflection.Past, FormLabel.Past, ta, "${stemI}ました"),
            ConjugatedForm(Inflection.Negative, FormLabel.PastNegative, pastNegative, "${stemI}ませんでした"),
            ConjugatedForm(Inflection.Te, FormLabel.Te, te, null),
            ConjugatedForm(Inflection.Potential, FormLabel.Potential, potential, potential.dropLast(1) + "ます"),
            ConjugatedForm(Inflection.Passive, FormLabel.Passive, passive, passive.dropLast(1) + "ます"),
            ConjugatedForm(Inflection.Causative, FormLabel.Causative, causative, causative.dropLast(1) + "ます"),
            ConjugatedForm(Inflection.Volitional, FormLabel.Volitional, volitional, "${stemI}ましょう"),
            ConjugatedForm(Inflection.Imperative, FormLabel.Imperative, imperative, "${te}ください"),
            ConjugatedForm(Inflection.Provisional, FormLabel.Provisional, provisional, null),
            ConjugatedForm(Inflection.Conditional, FormLabel.Conditional, "${ta}ら", "${stemI}ましたら"),
            ConjugatedForm(Inflection.Want, FormLabel.Want, "${stemI}たい", "${stemI}たいです"),
        )
    }

    private fun adjective(w: String, displayBase: String): List<ConjugatedForm> {
        val s = w.dropLast(1)
        return listOf(
            ConjugatedForm(null, FormLabel.Dictionary, displayBase, "${displayBase}です"),
            ConjugatedForm(Inflection.Negative, FormLabel.Negative, "${s}くない", "${s}くないです"),
            ConjugatedForm(Inflection.Past, FormLabel.Past, "${s}かった", "${s}かったです"),
            ConjugatedForm(Inflection.Negative, FormLabel.PastNegative, "${s}くなかった", "${s}くなかったです"),
            ConjugatedForm(Inflection.Te, FormLabel.Te, "${s}くて", null),
            ConjugatedForm(Inflection.Adverb, FormLabel.Adverb, "${s}く", null),
            ConjugatedForm(Inflection.Provisional, FormLabel.Provisional, "${s}ければ", null),
            ConjugatedForm(Inflection.Conditional, FormLabel.Conditional, "${s}かったら", null),
        )
    }
}
