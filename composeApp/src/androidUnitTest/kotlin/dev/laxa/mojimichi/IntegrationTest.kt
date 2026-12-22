package dev.laxa.mojimichi

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.laxa.mojimichi.core.answer.AnswerChecker
import dev.laxa.mojimichi.core.answer.ShakeReason
import dev.laxa.mojimichi.core.answer.Verdict
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.skip.ExamAnswer
import dev.laxa.mojimichi.core.srs.Card
import dev.laxa.mojimichi.core.srs.CardState
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.core.srs.HOUR_MS
import dev.laxa.mojimichi.data.backup.BackupManager
import dev.laxa.mojimichi.data.backup.RestoreMode
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.data.user.UserDatabase
import dev.laxa.mojimichi.platform.BackupStorage
import dev.laxa.mojimichi.platform.NoReminders
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.StudyItemFactory
import dev.laxa.mojimichi.study.StudyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Runs against the real dictionary built by tools/dictbuilder (skipped when it hasn't been built)
 * and an in-memory progress database.
 */
class IntegrationTest {
    private val dictFile = File("src/androidMain/assets/dict.db")
    private lateinit var dict: DictionaryRepository
    private lateinit var study: StudyRepository
    private lateinit var settings: SettingsRepository
    private lateinit var service: StudyService
    private lateinit var userDb: UserDatabase
    private val clock = FakeClock()

    class FakeClock(var t: Long = 1_800_000_000_000L) : AppClock {
        override fun now() = t
        override fun dayStart(at: Long) = at - at % DAY_MS
        override fun dayOffset() = 0L
    }

    private val ready get() = dictFile.exists()

    @BeforeTest
    fun setUp() {
        if (!ready) return
        val copy = File.createTempFile("dict", ".db").also { dictFile.copyTo(it, overwrite = true); it.deleteOnExit() }
        dict = DictionaryRepository(JdbcSqliteDriver("jdbc:sqlite:${copy.path}"), Dispatchers.IO)
        val userDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        UserDatabase.Schema.create(userDriver)
        userDb = UserDatabase(userDriver)
        study = StudyRepository(userDb, Dispatchers.IO)
        settings = SettingsRepository(userDb, Dispatchers.IO)
        service = StudyService(dict, study, settings, clock, NoReminders)
    }

    @Test fun searchJapaneseRomajiEnglishAndConjugated() = runBlocking {
        if (!ready) return@runBlocking
        assertEquals(1358280L, dict.search("食べる", Lang.English).words.first().summary.entSeq)
        assertEquals(1358280L, dict.search("taberu", Lang.English).words.first().summary.entSeq)
        assertTrue(dict.search("eat", Lang.English).words.take(5).any { it.summary.entSeq == 1358280L })
        val conj = dict.search("食べなかった", Lang.English).words
        assertTrue(conj.any { it.summary.entSeq == 1358280L && it.inflections.isNotEmpty() })
        assertEquals("生", dict.search("生", Lang.English).kanji.first().literal)
        assertTrue(dict.search("water", Lang.English).kanji.any { it.literal == "水" })
        // Japanese and romaji queries show glosses in the learner's meaning language too.
        assertTrue("makan" in dict.search("taberu", Lang.Indonesian).words.first().summary.glosses)
        assertTrue(dict.search("eat", Lang.English).kanji.none { it.literal == "\uFA19" })
    }

    @Test fun wordAtFindsTheTappedWord() = runBlocking {
        if (!ready) return@runBlocking
        val line = "電車に乗った"
        assertEquals("電車", dict.wordAt(line, 0))
        assertEquals("乗った", dict.wordAt(line, 3))
        assertTrue(dict.search(dict.wordAt(line, 3), Lang.English).words.any { it.summary.form == "乗る" })
    }

    @Test fun kanjiDataIsComplete() = runBlocking {
        if (!ready) return@runBlocking
        val k = assertNotNull(dict.kanji("生"))
        assertEquals("せい", k.primaryReading)
        assertTrue(dict.strokes("生").size == 5)
        assertTrue(dict.componentsOf("語").isNotEmpty())
        assertTrue(dict.wordsForKanji("生").any { it.form == "学生" })
        assertTrue(dict.radicalSearch(listOf("言", "口")).first.any { it.literal == "語" })
    }

    @Test fun pathLoads() = runBlocking {
        if (!ready) return@runBlocking
        val path = dict.learningPath()
        assertTrue(path.levelCount in 90..110)
        assertTrue(path.kanjiInLevel(1).size >= 20)
    }

    @Test fun lessonsReviewsAndUnlocking() = runBlocking {
        if (!ready) return@runBlocking
        service.sync()
        val first = service.nextLessonBatch()
        assertTrue(first.isNotEmpty())
        assertTrue(first.all { it.state == CardState.Lesson })
        service.completeLessons(first.map { it.key })
        clock.t += 5 * HOUR_MS
        val due = service.dueCards(Skill.Recognition)
        assertEquals(first.map { it.key }.toSet(), due.map { it.key }.toSet())
        // Answer everything right for a few weeks: items pass and kanji unlock.
        repeat(40) {
            service.dueCards(Skill.Recognition).forEach { service.submitReview(it.key, Skill.Recognition, 0, 0, 1000) }
            service.completeLessons(service.nextLessonBatch().map { it.key })
            clock.t += 12 * HOUR_MS
        }
        assertTrue(study.passedKeys().any { it.type == ItemType.Kanji })
    }

    @Test fun componentsCanBeTurnedOff() = runBlocking {
        if (!ready) return@runBlocking
        service.sync()
        val components = study.allCards().filter { it.type == ItemType.Component }
        assertTrue(components.isNotEmpty())
        val levelOne = dict.learningPath().kanjiInLevel(1)
        val lockedKanji = levelOne.count { k -> study.card(k.key) == null }
        assertTrue(lockedKanji > 0)
        // One component already in reviews keeps its progress while it rests.
        service.completeLessons(listOf(components.first().key))

        service.setLearnComponents(false)
        val cards = study.allCards()
        assertTrue(cards.filter { it.type == ItemType.Component }.all { it.state == CardState.Suspended })
        // Kanji that only needed components unlock at once; kanji built from other kanji still wait for those.
        val path = dict.learningPath()
        val onlyComponents = levelOne.filter { k -> path.prerequisitesOf(k.key).all { it.type == ItemType.Component } }
        assertTrue(onlyComponents.size > levelOne.size - lockedKanji)
        assertTrue(onlyComponents.all { k -> cards.any { it.key == k.key } })
        assertTrue(service.nextLessonBatch().none { it.type == ItemType.Component })

        service.setLearnComponents(true)
        val back = study.allCards().filter { it.type == ItemType.Component }
        assertEquals(CardState.Review, back.first { it.key == components.first().key }.state)
        assertTrue(back.filter { it.key != components.first().key }.all { it.state == CardState.Lesson })
    }

    @Test fun studyItemsHaveAnswers() = runBlocking {
        if (!ready) return@runBlocking
        val factory = StudyItemFactory(dict, study)
        val kanji = assertNotNull(factory.build(ItemKey.kanji("生"), Lang.English, true))
        assertTrue("life" in kanji.prompt.meanings.accepted)
        // Every on'yomi counts when an on'yomi is taught; a kun'yomi shakes.
        assertEquals(listOf("せい", "しょう"), kanji.prompt.readings?.accepted)
        assertIs<Verdict.Correct>(AnswerChecker.checkReading("しょう", kanji.prompt.readings!!))
        assertEquals(Verdict.Shake(ShakeReason.OtherReading), AnswerChecker.checkReading("いきる", kanji.prompt.readings!!))
        val word = assertNotNull(factory.build(ItemKey.word(1206900, "学生"), Lang.English, true))
        assertEquals("がくせい", word.speechText)
        assertTrue(word.furigana!!.isNotEmpty())
    }

    @Test fun kunReadingAcceptedWithOrWithoutOkurigana() = runBlocking {
        if (!ready) return@runBlocking
        val au = assertNotNull(StudyItemFactory(dict, study).build(ItemKey.kanji("逢"), Lang.English, true)).prompt.readings!!
        assertIs<Verdict.Correct>(AnswerChecker.checkReading("あ", au))
        assertIs<Verdict.Correct>(AnswerChecker.checkReading("あう", au))
    }

    @Test fun indonesianSakiAcceptsSebelum() = runBlocking {
        if (!ready) return@runBlocking
        val saki = assertNotNull(StudyItemFactory(dict, study).build(ItemKey.word(1387210, "先"), Lang.Indonesian, false))
        assertIs<Verdict.Correct>(AnswerChecker.checkMeaning("sebelum", saki.prompt.meanings))
    }

    @Test fun sameSpellingWordsKnowEachOther() = runBlocking {
        if (!ready) return@runBlocking
        val factory = StudyItemFactory(dict, study)
        val sora = assertNotNull(factory.build(ItemKey.word(1245280, "空"), Lang.English, true))
        val kara = assertNotNull(factory.build(ItemKey.word(1245290, "空"), Lang.English, true))
        assertNotNull(sora.twin)
        assertEquals(kara.prompt.readings?.accepted, sora.prompt.readings?.twin)
        assertTrue(kara.prompt.meanings.twin.isNotEmpty())
        assertNull(factory.build(ItemKey.word(1206900, "学生"), Lang.English, true)?.twin)
        // The hint is a word type only one of them has (人 ひと noun, 人 じん suffix), never an answer.
        val hito = assertNotNull(factory.build(ItemKey.word(1580640, "人"), Lang.English, true))
        val jin = assertNotNull(factory.build(ItemKey.word(1366410, "人"), Lang.English, true))
        assertEquals("n", hito.twin?.pos)
        assertEquals("suf", jin.twin?.pos)
    }

    @Test fun japaneseIsAnInterfaceLanguageOnly() = runBlocking {
        assertEquals(listOf(Lang.English, Lang.Indonesian), Lang.meaningLanguages)
        settings.update { it.copy(appLang = Lang.Japanese, meaningLang = Lang.Japanese) }
        val s = settings.current()
        assertEquals(Lang.Japanese, s.appLang)
        // A saved (or restored) Japanese meaning language falls back instead of showing no meanings.
        assertEquals(Lang.English, s.meaningLang)
    }

    @Test fun writingHasItsOwnDailyLimitAndPause() = runBlocking {
        if (!ready) return@runBlocking
        settings.update { it.copy(writingEnabled = true, writingDailyLimit = 2, writingSeedLimit = 3, lessonBatchSize = 5) }
        val now = clock.now()
        fun writing(lit: String, state: CardState) =
            Card(ItemKey.kanji(lit), Skill.Writing, 1, state, unlockedAt = now, cachedText = lit)
        study.saveAll("一二三四五六".map { writing(it.toString(), CardState.Lesson) })

        // Only today's allowance is offered, however many writing lessons are waiting.
        val batch = service.nextWritingLessonBatch()
        assertEquals(2, batch.size)
        assertEquals(2, service.dashboard().writingLessons)
        assertEquals(6, service.dashboard().writingLessonsWaiting)
        service.completeLessons(batch.map { it.key }, Skill.Writing)
        assertTrue(service.nextWritingLessonBatch().isEmpty())
        assertTrue(service.dashboard().writingDailyLimitReached)

        // Next day: allowed again, unless too many writing items sit at Seed.
        clock.t += DAY_MS
        assertEquals(2, service.nextWritingLessonBatch().size)
        study.saveAll(listOf(writing("七", CardState.Learning)))
        assertTrue(service.nextWritingLessonBatch().isEmpty())
        assertTrue(service.dashboard().writingPaused)
        // Reading lessons are unaffected by writing.
        assertTrue(service.dashboard().lessonsAvailable > 0 || service.dashboard().lessonsWaiting == 0)
    }

    @Test fun passingAnExamSkipsTheLevel() = runBlocking {
        if (!ready) return@runBlocking
        service.sync()
        val exam = service.buildExam(1)
        val result = service.applyExam(exam, exam.items.map { ExamAnswer(it, it != exam.words.first()) })
        assertTrue(result.passed)
        assertEquals(CardState.Lesson, study.card(exam.words.first())!!.state)
        assertTrue(study.card(exam.kanji.first())!!.passed)
        assertTrue(exam.untestedWords.all { study.card(it)?.state == CardState.Verify })
        assertTrue(settings.current().currentLevel >= 2)
    }

    @Test fun backupRoundTripAndMerge() = runBlocking {
        if (!ready) return@runBlocking
        service.sync()
        service.completeLessons(service.nextLessonBatch().map { it.key })
        val storage = MemoryStorage()
        val backup = BackupManager(userDb, study, settings, storage, clock, { "test" }, Dispatchers.IO)
        val bytes = backup.export()
        val before = study.allCards().sortedBy { it.key.raw + it.skill }
        val logsBefore = study.allLogs().size
        backup.restore(backup.read(bytes), RestoreMode.Replace, alsoSettings = true)
        assertEquals(before, study.allCards().sortedBy { it.key.raw + it.skill })
        backup.restore(backup.read(bytes), RestoreMode.Merge, alsoSettings = false)
        assertEquals(logsBefore, study.allLogs().size, "merging the same backup must not duplicate reviews")
        assertTrue(storage.files.keys.any { it.contains("before-restore") })
    }

    private class MemoryStorage : BackupStorage {
        val files = mutableMapOf<String, ByteArray>()
        override suspend fun listSnapshots() = files.keys.toList()
        override suspend fun writeSnapshot(name: String, bytes: ByteArray) { files[name] = bytes }
        override suspend fun readSnapshot(name: String) = files[name]
        override suspend fun deleteSnapshot(name: String) { files.remove(name) }
        override suspend fun writeToFolder(folderUri: String, name: String, bytes: ByteArray) = false
        override suspend fun listFolder(folderUri: String) = emptyList<String>()
        override suspend fun deleteFromFolder(folderUri: String, name: String) = Unit
        override fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()
        override fun gunzip(bytes: ByteArray): ByteArray = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
        override val deviceName = "test"
        override val appVersion = "test"
    }
}
