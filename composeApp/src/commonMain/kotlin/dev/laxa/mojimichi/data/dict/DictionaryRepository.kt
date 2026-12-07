package dev.laxa.mojimichi.data.dict

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import dev.laxa.mojimichi.core.deinflect.Deinflector
import dev.laxa.mojimichi.core.kana.Kana
import dev.laxa.mojimichi.core.kana.Romaji
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.path.LearningPath
import dev.laxa.mojimichi.core.path.PathItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Read-only access to the bundled dictionary (dict.db). */
class DictionaryRepository(
    private val driver: SqlDriver,
    private val io: CoroutineDispatcher,
) {
    private val db = DictDatabase(driver)
    private val json = Json { ignoreUnknownKeys = true }
    private fun list(text: String?): List<String> = if (text.isNullOrEmpty()) emptyList() else json.decodeFromString(text)

    // ------------------------------------------------------------------ kanji

    suspend fun kanji(literal: String): KanjiInfo? = withContext(io) {
        db.kanjiQueries.byLiteral(literal).executeAsOneOrNull()?.toInfo()
    }

    suspend fun kanjiMany(literals: Collection<String>): List<KanjiInfo> = withContext(io) {
        if (literals.isEmpty()) return@withContext emptyList()
        val rows = db.kanjiQueries.byLiterals(literals).executeAsList().associateBy { it.literal }
        literals.mapNotNull { rows[it]?.toInfo() }
    }

    suspend fun strokes(literal: String): List<StrokeData> = withContext(io) {
        db.kanjiQueries.strokesFor(literal).executeAsList().map { StrokeData(it.idx.toInt(), it.type, it.path) }
    }

    suspend fun componentsOf(literal: String): List<ComponentInfo> = withContext(io) {
        db.componentQueries.forKanji(literal).executeAsList().map { it.toInfo() }
    }

    suspend fun component(id: String): ComponentInfo? = withContext(io) {
        db.componentQueries.byId(id).executeAsOneOrNull()?.toInfo()
    }

    suspend fun allComponents(): List<ComponentInfo> = withContext(io) {
        db.componentQueries.all().executeAsList().map { it.toInfo() }
    }

    suspend fun kanjiUsingComponent(id: String): List<KanjiInfo> = withContext(io) {
        db.componentQueries.kanjiUsing(id).executeAsList().map { it.toInfo() }
    }

    /** Kanji containing every selected component, and the components still possible to add. */
    suspend fun radicalSearch(ids: List<String>): Pair<List<KanjiInfo>, Set<String>> = withContext(io) {
        if (ids.isEmpty()) return@withContext emptyList<KanjiInfo>() to emptySet()
        val kanji = db.componentQueries.kanjiWithAll(ids, ids.size.toLong()).executeAsList().map { it.toInfo() }
        val possible = db.componentQueries.componentsCooccurringWith(ids, ids.size.toLong()).executeAsList().toSet()
        kanji to possible
    }

    suspend fun kanjiByFilter(kanjiSet: String?, jlpt: Int?, grade: Int?, strokes: Int?, limit: Long = 300): List<KanjiInfo> =
        withContext(io) {
            db.kanjiQueries.byFilter(kanjiSet, jlpt?.toLong(), grade?.toLong(), strokes?.toLong(), limit).executeAsList().map { it.toInfo() }
        }

    suspend fun wordsForKanji(literal: String, limit: Long = 40, lang: Lang = Lang.English): List<KanjiWord> = withContext(io) {
        db.wordQueries.wordsForKanji(literal, limit).executeAsList().map { row ->
            KanjiWord(
                reading = row.kw_reading,
                form = row.kw_form,
                summary = summary(row.ent_seq, row.kw_form, row.primary_reading, row.common, row.jlpt, row.priority, lang),
            )
        }
    }

    // ------------------------------------------------------------------ words

    suspend fun word(entSeq: Long): WordDetail? = withContext(io) { wordBlocking(entSeq) }

    private fun wordBlocking(entSeq: Long): WordDetail? {
        val w = db.wordQueries.wordById(entSeq).executeAsOneOrNull() ?: return null
        val tr = db.wordQueries.translationsFor(entSeq, Lang.Indonesian.code).executeAsList().associateBy { it.sense_idx.toInt() }
        return WordDetail(
            entSeq = entSeq,
            priority = w.priority.toInt(),
            common = w.common == 1L,
            jlpt = w.jlpt?.toInt(),
            primaryForm = w.primary_form,
            primaryReading = w.primary_reading,
            forms = db.wordQueries.formsFor(entSeq).executeAsList().map { WordForm(it.text, list(it.tags), it.common == 1L) },
            readings = db.wordQueries.readingsFor(entSeq).executeAsList().map {
                WordReading(it.text, list(it.applies_to), list(it.tags), it.common == 1L, it.pitch)
            },
            senses = db.wordQueries.sensesFor(entSeq).executeAsList().map { s ->
                val t = tr[s.idx.toInt()]
                WordSense(
                    index = s.idx.toInt(), pos = list(s.pos), misc = list(s.misc), field = list(s.field_), dialect = list(s.dialect),
                    info = list(s.info), appliesToForms = list(s.applies_to_forms), appliesToReadings = list(s.applies_to_readings),
                    glosses = list(s.glosses), translated = t?.let { list(it.glosses) }, translationVerified = t?.verified == 1L,
                )
            },
        )
    }

    suspend fun furigana(entSeq: Long, form: String, reading: String): List<FuriganaSegment>? = withContext(io) {
        db.wordQueries.furiganaFor(entSeq, form).executeAsList().firstOrNull { it.reading == reading }?.segments
            ?.split('|')?.map { seg ->
                val i = seg.indexOf(':')
                if (i < 0) FuriganaSegment(seg, null) else FuriganaSegment(seg.substring(0, i), seg.substring(i + 1))
            }
    }

    suspend fun sentences(entSeq: Long, limit: Long = 5): List<ExampleSentence> = withContext(io) {
        db.wordQueries.sentencesFor(entSeq, limit).executeAsList().map { ExampleSentence(it.id, it.jp, it.en, it.id_text, it.word_form) }
    }

    suspend fun summaries(ids: List<Long>, lang: Lang): List<WordSummary> = withContext(io) { summariesBlocking(ids, lang) }

    private fun summariesBlocking(ids: List<Long>, lang: Lang): List<WordSummary> {
        if (ids.isEmpty()) return emptyList()
        val rows = db.wordQueries.wordsByIds(ids).executeAsList().associateBy { it.ent_seq }
        return ids.mapNotNull { id ->
            val w = rows[id] ?: return@mapNotNull null
            summary(id, w.primary_form, w.primary_reading, w.common, w.jlpt, w.priority, lang)
        }
    }

    private fun summary(entSeq: Long, form: String?, reading: String, common: Long, jlpt: Long?, priority: Long, lang: Lang = Lang.English): WordSummary {
        val senses = db.wordQueries.sensesFor(entSeq).executeAsList()
        val translated = if (lang == Lang.Indonesian) {
            db.wordQueries.translationsFor(entSeq, lang.code).executeAsList().flatMap { list(it.glosses) }
        } else {
            emptyList()
        }
        val glosses = translated.ifEmpty { senses.take(3).flatMap { list(it.glosses).take(3) } }
        return WordSummary(entSeq, form, reading, glosses, common == 1L, jlpt?.toInt(), priority.toInt(), untranslated = lang != Lang.English && translated.isEmpty())
    }

    // ------------------------------------------------------------------ search

    suspend fun search(raw: String, lang: Lang, limit: Int = 60): SearchResults = withContext(io) {
        val query = Kana.normalizeWidth(raw).trim()
        if (query.isEmpty()) return@withContext SearchResults(raw, emptyList(), emptyList(), null)

        if (Kana.hasJapanese(query)) {
            val kanji = db.kanjiQueries.byLiterals(Kana.kanjiIn(query)).executeAsList().map { it.toInfo() }
            val words = japaneseWordHits(query, limit, lang)
            return@withContext SearchResults(raw, kanji.sortedBy { Kana.kanjiIn(query).indexOf(it.literal) }, words, null)
        }

        val converted = Romaji.convert(query.lowercase().replace(" ", ""), final = true).takeIf { !Romaji.hasLatin(it) }
        val hits = LinkedHashMap<Long, WordHit>()
        if (converted != null) japaneseWordHits(converted, 20, lang).forEach { hits.putIfAbsent(it.summary.entSeq, it) }
        glossHits(query, lang, limit).forEach { hits.putIfAbsent(it.summary.entSeq, it) }
        val kanji = kanjiByMeaning(query, lang)
        SearchResults(raw, kanji, hits.values.take(limit), converted)
    }

    private fun japaneseWordHits(query: String, limit: Int, lang: Lang): List<WordHit> {
        val hira = Kana.toHiragana(query)
        val ordered = LinkedHashMap<Long, WordHit>()
        fun addAll(ids: List<Long>, via: String? = null, inflections: List<dev.laxa.mojimichi.core.deinflect.Inflection> = emptyList()) {
            for (s in summariesBlocking(ids.filter { it !in ordered }, lang)) ordered[s.entSeq] = WordHit(s, inflections, via)
        }
        val lim = limit.toLong()
        addAll(db.wordQueries.idsByFormExact(query, lim).executeAsList().map { it.ent_seq })
        if (Kana.isAllKana(query)) addAll(db.wordQueries.idsByReadingExact(hira, lim).executeAsList().map { it.ent_seq })

        for (candidate in Deinflector.deinflect(query).drop(1)) {
            val viaForm = db.wordQueries.idsByFormExact(candidate.text, 10).executeAsList().map { it.ent_seq }
            val viaReading = if (Kana.isAllKana(candidate.text)) {
                db.wordQueries.idsByReadingExact(Kana.toHiragana(candidate.text), 10).executeAsList().map { it.ent_seq }
            } else {
                emptyList()
            }
            val matching = (viaForm + viaReading).distinct().filter { id ->
                val pos = db.wordQueries.sensesFor(id).executeAsList().flatMap { list(it.pos) }
                candidate.matches(pos)
            }
            addAll(matching, candidate.text, candidate.reasons)
        }

        val end = query + '￿'
        addAll(db.wordQueries.idsByFormPrefix(query, end, lim).executeAsList().map { it.ent_seq })
        if (Kana.isAllKana(query)) addAll(db.wordQueries.idsByReadingPrefix(hira, hira + '￿', lim).executeAsList().map { it.ent_seq })
        return ordered.values.take(limit)
    }

    /**
     * The word that starts at [start] in [text], for tapping into camera text: the longest stretch
     * (up to 12 characters) that is a dictionary form or reading, or an inflection of one
     * (乗った). Falls back to the single character.
     */
    suspend fun wordAt(text: String, start: Int): String = withContext(io) {
        val rest = text.substring(start)
        (minOf(rest.length, 12) downTo 2).map { rest.substring(0, it) }.firstOrNull(::isWord) ?: rest.take(1)
    }

    private fun isWord(text: String): Boolean {
        fun exists(t: String) = db.wordQueries.idsByFormExact(t, 1).executeAsList().isNotEmpty() ||
            (Kana.isAllKana(t) && db.wordQueries.idsByReadingExact(Kana.toHiragana(t), 1).executeAsList().isNotEmpty())
        if (exists(text)) return true
        return Deinflector.deinflect(text).drop(1).any { candidate ->
            val ids = db.wordQueries.idsByFormExact(candidate.text, 10).executeAsList().map { it.ent_seq } +
                if (Kana.isAllKana(candidate.text)) db.wordQueries.idsByReadingExact(Kana.toHiragana(candidate.text), 10).executeAsList().map { it.ent_seq } else emptyList()
            ids.any { id -> candidate.matches(db.wordQueries.sensesFor(id).executeAsList().flatMap { list(it.pos) }) }
        }
    }

    private fun ftsQuery(text: String): String {
        val words = text.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }
        return if (words.size == 1) words[0] + "*" else "\"" + words.joinToString(" ") + "\""
    }

    private fun glossHits(query: String, lang: Lang, limit: Int): List<WordHit> {
        val match = ftsQuery(query)
        if (match.isBlank() || match == "*") return emptyList()
        val tables = buildList {
            if (lang == Lang.Indonesian) add("gloss_fts_id")
            add("gloss_fts")
        }
        val q = query.lowercase().trim().removePrefix("to ")
        val scored = LinkedHashMap<Long, Pair<Int, Int>>() // entSeq -> (exactness, priority)
        for (table in tables) {
            val sql = "SELECT g.ent_seq, g.text, w.priority, g.sense_idx FROM $table g JOIN word w ON w.ent_seq = g.ent_seq " +
                "WHERE g.text MATCH ? ORDER BY w.priority LIMIT 600"
            driver.executeQuery(null, sql, { cursor ->
                while (cursor.next().value) {
                    val id = cursor.getLong(0)!!
                    val glosses = cursor.getString(1)!!.lowercase().split("; ").map { it.removePrefix("to ").trim() }
                    val primarySense = cursor.getLong(3) == 0L
                    // Best: the query is the first meaning of the word's main sense (食べる for "eat"),
                    // then the first meaning of another sense, any meaning, a prefix, anything else.
                    val exact = when {
                        glosses.first() == q && primarySense -> 0
                        glosses.first() == q -> 1
                        q in glosses -> 2
                        glosses.any { it.startsWith(q) } -> 3
                        else -> 4
                    }
                    val previous = scored[id]
                    val entry = exact to cursor.getLong(2)!!.toInt()
                    if (previous == null || entry.first < previous.first) scored[id] = entry
                }
                QueryResult.Unit
            }, 1) { bindString(0, match) }
        }
        val ids = scored.entries.sortedWith(compareBy({ it.value.first }, { it.value.second })).take(limit).map { it.key }
        return summariesBlocking(ids, lang).map { WordHit(it, emptyList(), null) }
    }

    private fun kanjiByMeaning(query: String, lang: Lang): List<KanjiInfo> {
        val match = ftsQuery(query)
        if (match.isBlank() || match == "*") return emptyList()
        val table = if (lang == Lang.Indonesian) "kanji_meaning_fts_id" else "kanji_meaning_fts"
        val q = query.lowercase().trim()
        val found = mutableListOf<Pair<String, Boolean>>()
        driver.executeQuery(null, "SELECT literal, text FROM $table WHERE text MATCH ? LIMIT 200", { cursor ->
            while (cursor.next().value) {
                val meanings = cursor.getString(1)!!.lowercase().split("; ")
                found += cursor.getString(0)!! to (q in meanings)
            }
            QueryResult.Unit
        }, 1) { bindString(0, match) }
        val infos = db.kanjiQueries.byLiterals(found.map { it.first }).executeAsList().map { it.toInfo() }.associateBy { it.literal }
        return found.sortedWith(compareBy({ !it.second }, { infos[it.first]?.freqRank ?: 9999 }))
            .mapNotNull { infos[it.first] }
            .filter { it.kanjiSet != "other" || it.freqRank != null }
            .take(12)
    }

    // ------------------------------------------------------------------ learning path and metadata

    suspend fun learningPath(): LearningPath = withContext(io) {
        val items = db.pathQueries.allItems().executeAsList().map {
            PathItem(it.seq.toInt(), it.level.toInt(), ItemKey(it.item_key), it.track == "more")
        }
        val prereqs = db.pathQueries.allPrerequisites().executeAsList()
            .groupBy({ ItemKey(it.item_key) }, { ItemKey(it.requires_key) })
        LearningPath(items, prereqs)
    }

    suspend fun twinsOf(key: ItemKey): List<ItemKey> = withContext(io) {
        db.pathQueries.twinsOf(key.raw).executeAsList().map(::ItemKey)
    }

    suspend fun mnemonics(key: ItemKey, lang: Lang): Map<String, Pair<String, Boolean>> = withContext(io) {
        db.pathQueries.mnemonicsFor(key.raw, lang.code).executeAsList().associate { it.kind to (it.text to (it.draft == 1L)) }
    }

    /** Answers that also count as correct for [key] in [lang] (a word's apply to all its forms). */
    suspend fun extraAnswers(key: ItemKey, lang: Lang): List<String> = withContext(io) {
        val k = key.entSeq?.let { "w:$it" } ?: key.raw
        db.pathQueries.extraAnswers(k, lang.code).executeAsOneOrNull()?.let { json.decodeFromString<List<String>>(it) }.orEmpty()
    }

    suspend fun meta(key: String): String? = withContext(io) { db.pathQueries.metaValue(key).executeAsOneOrNull() }

    suspend fun attributions(): List<Attribution> = withContext(io) {
        val raw = db.pathQueries.metaValue("attribution").executeAsOneOrNull() ?: return@withContext emptyList()
        json.decodeFromString<List<Map<String, String>>>(raw).map {
            Attribution(it["name"].orEmpty(), it["license"].orEmpty(), it["url"].orEmpty(), it["text"].orEmpty())
        }
    }

    /** Translation and mnemonic coverage per language; see tools/dictbuilder/dictbuilder/coverage.py. */
    suspend fun coverage(): List<LanguageCoverage> = withContext(io) {
        val raw = db.pathQueries.metaValue("coverage").executeAsOneOrNull() ?: return@withContext emptyList()
        val root = json.parseToJsonElement(raw).jsonObject
        val totals = root.getValue("totals").jsonObject.mapValues { it.value.jsonPrimitive.int }
        fun share(pair: JsonElement, total: Int?) = pair.jsonArray.let { CoverageShare(it[0].jsonPrimitive.int, it[1].jsonPrimitive.int, total ?: 0) }
        root.getValue("languages").jsonObject.map { (lang, data) ->
            val o = data.jsonObject
            LanguageCoverage(
                lang = lang,
                meanings = o["meanings"]?.jsonObject?.mapValues { (scope, v) -> share(v, totals[scope]) }.orEmpty(),
                mnemonics = o["mnemonics"]?.let { share(it, totals["course_items"]) },
            )
        }
    }

    // ------------------------------------------------------------------ mapping

    private fun Kanji.toInfo() = KanjiInfo(
        literal = literal, strokes = strokes.toInt(), grade = grade?.toInt(), kanjiSet = kanji_set, jlpt = jlpt?.toInt(),
        freqRank = freq_rank?.toInt(), meanings = list(meanings), meaningsId = meanings_id?.let(::list),
        meaningsIdVerified = meanings_id_verified == 1L,
        onReadings = list(on_readings), kunReadings = list(kun_readings), nanori = list(nanori),
        primaryReading = primary_reading, primaryReadingType = primary_reading_type, lookalikes = list(lookalikes),
        hasStrokes = stroke_count_vg > 0,
    )

    private fun Component.toInfo() = ComponentInfo(id, glyph, name, name_id, strokes.toInt())
}
