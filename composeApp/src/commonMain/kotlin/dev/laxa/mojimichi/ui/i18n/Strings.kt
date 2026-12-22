package dev.laxa.mojimichi.ui.i18n

import androidx.compose.runtime.staticCompositionLocalOf
import dev.laxa.mojimichi.core.deinflect.FormLabel
import dev.laxa.mojimichi.core.deinflect.Inflection
import dev.laxa.mojimichi.core.model.ItemType
import dev.laxa.mojimichi.core.model.Lang
import dev.laxa.mojimichi.core.srs.Stage
import dev.laxa.mojimichi.core.stroke.Strictness
import dev.laxa.mojimichi.data.user.ReviewOrder
import dev.laxa.mojimichi.data.user.ThemeMode
import dev.laxa.mojimichi.ui.components.ReportTopic

/**
 * Every piece of interface text. Kotlin objects rather than resource files: both languages are
 * checked by the compiler (an Indonesian string can't be missing) and behave the same on iOS.
 */
interface Strings {
    val appName: String get() = "Mojimichi"
    val tagline: String

    // common
    val ok: String
    val cancel: String
    val save: String
    val delete: String
    val close: String
    val back: String
    val next: String
    val done: String
    val retry: String
    val start: String
    val edit: String
    val add: String
    val remove: String
    val loading: String
    val errorGeneric: String
    val undo: String
    val search: String
    val never: String
    fun count(n: Int, one: String, many: String): String = "$n ${if (n == 1) one else many}"

    // items
    fun itemType(type: ItemType): String
    fun itemTypePlural(type: ItemType): String
    fun stage(stage: Stage): String
    val meaning: String
    val reading: String
    val onyomi: String
    val kunyomi: String
    val nanori: String
    fun meaningQuestion(type: ItemType): String
    fun readingQuestion(type: ItemType): String
    fun language(lang: Lang): String

    // onboarding
    val welcomeTitle: String
    val welcomeBody: String
    val appLanguage: String
    val meaningLanguage: String
    val indonesianNote: String
    val startFresh: String
    val startFreshBody: String
    val takePlacement: String
    val takePlacementBody: String
    val restoreBackup: String
    val restoreBackupBody: String
    val preparingDictionary: String

    // navigation
    val tabHome: String
    val tabStudy: String
    val tabDictionary: String
    val tabLists: String
    val tabSettings: String

    // home
    fun level(n: Int): String
    fun levelProgress(passed: Int, needed: Int, total: Int): String
    val lessons: String
    val reviews: String
    val startLessons: String
    val startReviews: String
    val noLessons: String
    val noReviews: String
    fun nextReview(relative: String): String
    val lessonsPaused: String
    fun lessonsPausedBody(limit: Int): String
    val dailyLimitReached: String
    val writing: String
    val writingLessons: String
    val writingReviews: String
    val forecast24h: String
    val forecastWeek: String
    val backupWarning: String
    val backupWarningBody: String
    fun leeches(n: Int): String
    fun awaitingVerification(n: Int): String
    val skipAhead: String
    val skipAheadBody: String
    val stats: String
    val vacationActive: String
    fun inMinutes(m: Int): String
    fun inHours(h: Int): String
    fun inDays(d: Int): String
    val now: String
    fun daysAgo(d: Int): String
    val today: String

    // study tab
    val levels: String
    val currentLevel: String
    val levelSkipped: String
    val levelReopened: String
    val levelLocked: String
    val levelExam: String
    val takeExam: String
    fun examCoolingDown(relative: String): String
    val examAlreadyPassed: String
    val placementTest: String
    val placementBody: String
    val extraStudy: String
    val extraStudyBody: String
    val recentMistakes: String
    val leechesTitle: String
    val leechesBody: String
    val lookalikeDrill: String

    // lessons
    fun lessonProgress(i: Int, n: Int): String
    val quizTime: String
    val quizBody: String
    fun lessonsDone(n: Int): String
    val mnemonic: String
    val readingMnemonic: String
    val writeOwnMnemonic: String
    val draftLabel: String
    val myMnemonic: String
    val noMnemonic: String
    val strokeOrder: String
    val usedInKanji: String
    val kanjiInWord: String
    val exampleSentences: String
    val exampleWords: String
    val partOfSpeech: String
    val componentsTitle: String
    val startQuiz: String

    // reviews and answers
    val answerHint: String
    val readingHint: String
    fun readingHintFor(type: String): String
    val submit: String
    val correct: String
    val incorrect: String
    val typoForgiven: String
    fun shakeOtherReading(type: String?): String
    fun shakeOtherWord(display: String): String
    fun twinCuePos(label: String): String
    fun twinNote(display: String): String
    val shakeKanaInMeaning: String
    val shakeLatin: String
    val shakeEmpty: String
    val showDetails: String
    val hideDetails: String
    val iMadeATypo: String
    val sessionSummary: String
    fun accuracy(percent: Int): String
    fun itemsReviewed(n: Int): String
    val wrongItems: String
    val endSession: String
    val quitTitle: String
    val quitBody: String
    val quit: String
    val keepGoing: String
    val answerWas: String
    val speak: String
    val translatedMarker: String

    // exams
    fun examTitle(level: Int): String
    val examIntro: String
    val examRules: List<String>
    fun examTimeRule(seconds: Int): String
    fun examPassRule(percent: Int): String
    val examStart: String
    fun examSecondsLeft(s: Int): String
    val examPassed: String
    val examFailed: String
    fun examScore(kanjiPercent: Int, wordPercent: Int): String
    fun examRetry(relative: String): String
    fun examToLessons(n: Int): String
    fun examToVerify(n: Int): String
    val placementIntro: String
    fun placementResult(level: Int): String
    val placementStartThere: String
    val placementStartAtOne: String
    val iKnowThis: String
    val itemCheckTitle: String
    val itemCheckPassed: String
    val itemCheckFailed: String
    val timeUp: String

    // writing
    val writingTitle: String
    val trace: String
    val guided: String
    val fromMemory: String
    fun strokeOf(i: Int, n: Int): String
    val wrongShape: String
    val wrongDirection: String
    val wrongOrder: String
    val tooShort: String
    val showAnswer: String
    val clear: String
    fun writingResult(misses: Int): String
    val writeTheKanji: String
    val endingsNotChecked: String
    val practiceWriting: String
    val noStrokeData: String

    // dictionary
    val searchHint: String
    val radicals: String
    val handwriting: String
    val camera: String
    val recent: String
    val clearHistory: String
    val noResults: String
    val kanjiSection: String
    val wordsSection: String
    fun deinflected(from: String, reasons: String): String
    fun inflection(i: Inflection): String
    fun romajiAs(kana: String): String
    val drawHere: String
    val downloadInkModel: String
    val inkModelBody: String
    val selectComponents: String
    fun resultCount(n: Int): String
    val cameraHint: String
    val cameraPermission: String
    val cameraPause: String
    val cameraResume: String
    val tapToSearch: String
    val searchLine: String

    val reportProblem: String
    fun reportTitle(label: String): String
    fun reportTopic(topic: ReportTopic): String
    val reportNote: String
    val reportGithubNote: String
    val reportOpen: String
    val commonWord: String
    fun jlpt(n: Int): String

    // kanji and word pages
    fun strokes(n: Int): String
    fun grade(n: Int): String
    fun frequency(n: Int): String
    val joyo: String
    val jinmeiyo: String
    val otherKanji: String
    val primaryReading: String
    val otherReadings: String

    /** A short label for a JMdict part-of-speech tag ("n" -> "noun"). */
    fun pos(tag: String): String
    val wordsByReading: String
    val lookalikes: String
    val studyStatus: String
    val notStudied: String
    val waitingForLesson: String
    val addToStudy: String
    val addedToStudy: String
    val suspend: String
    val unsuspend: String
    val notes: String
    val notesHint: String
    val synonyms: String
    val addSynonym: String
    val pitchAccent: String
    val conjugation: String
    val plain: String
    val polite: String
    fun formLabel(l: FormLabel): String
    val otherForms: String
    val addToList: String
    val newList: String
    val listName: String
    val senses: String

    // lists
    val listsTitle: String
    val noLists: String
    fun itemCount(n: Int): String
    val studyList: String
    val deleteListConfirm: String
    val rename: String
    val listEmpty: String

    // settings
    val settingsTitle: String
    val sectionLanguage: String
    val sectionStudy: String
    val sectionWriting: String
    val sectionExams: String
    val sectionAppearance: String
    val sectionNotifications: String
    val sectionAudio: String
    val sectionData: String
    val acceptEnglish: String
    val acceptEnglishBody: String
    val dailyNewLimit: String
    val dailyNewLimitBody: String
    val lessonBatch: String
    val seedLimit: String
    val seedLimitBody: String
    val retention: String
    val retentionBody: String
    val reviewOrder: String
    fun reviewOrderName(o: ReviewOrder): String
    val extraVocab: String
    val extraVocabBody: String
    val learnComponents: String
    val learnComponentsBody: String
    val writingEnabled: String
    val writingEnabledBody: String
    val strictnessTitle: String
    fun strictness(s: Strictness): String
    val examSeconds: String
    val off: String
    val examPass: String
    val verificationsPerDay: String
    val themeTitle: String
    fun themeName(m: ThemeMode): String
    val reminders: String
    val remindersBody: String
    val autoplay: String
    val installVoice: String
    val voiceMissing: String
    val vacation: String
    val vacationBody: String
    val backupAndRestore: String
    val about: String
    val dataSources: String
    fun version(v: String): String

    // backup
    val lastSnapshot: String
    val lastExport: String
    val lastFolderBackup: String
    val exportNow: String
    val exportDone: String
    val chooseFolder: String
    val backupToFolderNow: String
    val folderNotSet: String
    val folderBackupDone: String
    val folderBackupFailed: String
    val restoreFromFile: String
    val snapshots: String
    val restoreTitle: String
    fun restorePreview(level: Int, cards: Int, reviews: Int, device: String): String
    val restoreReplace: String
    val restoreReplaceBody: String
    val restoreMerge: String
    val restoreMergeBody: String
    val alsoRestoreSettings: String
    val restoreConfirm: String
    val restoreDone: String
    val backupUnreadable: String
    val backupTooNew: String
    val backupExplain: String
    val noSnapshots: String

    // stats and about
    val statsTitle: String
    val reviewsPerDay: String
    val totalReviews: String
    val joyoGrid: String
    val aboutBody: String
    val licenseNote: String
    val coverageTitle: String
    fun coverageMeanings(course: Int, common: Int, all: Int, reviewed: Int): String
    fun coverageMnemonics(written: Int, reviewed: Int): String
    val coverageSource: String
    val englishOnly: String
    val openSourceLibraries: String
    val writingDailyLimit: String
    val writingDailyLimitBody: String
    val writingSeedLimit: String
    val writingSeedLimitBody: String
    fun writingPausedBody(limit: Int): String
    val writingDailyLimitReached: String
    val writingFreehand: String
    val writingFreehandBody: String
}

val LocalStrings = staticCompositionLocalOf<Strings> { EnStrings }

/** The language meanings are shown and answered in. */
val LocalMeaningLang = staticCompositionLocalOf { Lang.English }

fun stringsFor(lang: Lang): Strings = when (lang) {
    Lang.English -> EnStrings
    Lang.Indonesian -> IdStrings
    Lang.Japanese -> JaStrings
}
