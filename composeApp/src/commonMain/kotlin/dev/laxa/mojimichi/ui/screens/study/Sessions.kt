package dev.laxa.mojimichi.ui.screens.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.session.ItemTally
import dev.laxa.mojimichi.core.session.SessionMode
import dev.laxa.mojimichi.core.skip.ExamAnswer
import dev.laxa.mojimichi.core.skip.ExamResult
import dev.laxa.mojimichi.core.skip.LevelExam
import dev.laxa.mojimichi.core.skip.PlacementTest
import dev.laxa.mojimichi.core.srs.DAY_MS
import dev.laxa.mojimichi.data.user.AppSettings
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.data.user.StudyRepository
import dev.laxa.mojimichi.platform.Edition
import dev.laxa.mojimichi.platform.SpeechService
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.ExamAvailability
import dev.laxa.mojimichi.study.StudyItem
import dev.laxa.mojimichi.study.StudyItemFactory
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.components.EmptyState
import dev.laxa.mojimichi.ui.components.ItemTile
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.Loading
import dev.laxa.mojimichi.ui.components.ReportButton
import dev.laxa.mojimichi.ui.components.ReportSubject
import dev.laxa.mojimichi.ui.components.percent
import dev.laxa.mojimichi.ui.components.relativeTime
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.navigation.Practice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private suspend fun StudyItemFactory.buildAll(keys: List<ItemKey>, s: AppSettings, details: Boolean): List<StudyItem> =
    keys.mapNotNull { build(it, s.meaningLang, s.acceptEnglishWhileDraft, details) }

/** Loads an item's full details on demand (review feedback). */
@Composable
fun LazyDetails(item: StudyItem, onOpen: (ItemKey) -> Unit) {
    val factory = koinInject<StudyItemFactory>()
    val settings = koinInject<SettingsRepository>()
    val speech = koinInject<SpeechService>()
    val full by produceState<StudyItem?>(null, item.key) {
        val s = settings.current()
        value = factory.build(item.key, s.meaningLang, s.acceptEnglishWhileDraft, details = true)
    }
    full?.let { ItemDetails(it, onOpen, onSpeak = speech::speak) }
}

@Composable
private fun QuitDialog(show: Boolean, onDismiss: () -> Unit, onQuit: () -> Unit) {
    if (!show) return
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.quitTitle) },
        text = { Text(s.quitBody) },
        confirmButton = { TextButton(onClick = onQuit) { Text(s.quit) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.keepGoing) } },
    )
}

// ====================================================================== lessons

sealed interface LessonPhase {
    data object Loading : LessonPhase
    data class Pages(val index: Int) : LessonPhase
    data object Quiz : LessonPhase
    data class Done(val count: Int) : LessonPhase
}

class LessonViewModel(
    private val service: StudyService,
    private val factory: StudyItemFactory,
    private val settings: SettingsRepository,
    private val study: StudyRepository,
    clock: AppClock,
) : QuizViewModel(clock) {
    val phase = MutableStateFlow<LessonPhase>(LessonPhase.Loading)
    var lessonItems: List<StudyItem> = emptyList()
        private set

    init {
        viewModelScope.launch {
            val s = settings.current()
            lessonItems = factory.buildAll(service.nextLessonBatch().map { it.key }, s, details = true)
            phase.value = if (lessonItems.isEmpty()) LessonPhase.Done(0) else LessonPhase.Pages(0)
        }
    }

    fun page(index: Int) {
        phase.value = LessonPhase.Pages(index.coerceIn(0, lessonItems.lastIndex))
    }

    fun startQuiz() {
        startSession(lessonItems, SessionMode.LessonQuiz)
        phase.value = LessonPhase.Quiz
    }

    fun saveMnemonic(key: ItemKey, kind: String, text: String) = viewModelScope.launch {
        val s = settings.current()
        study.putUserMnemonic(key, s.meaningLang, kind, text, clock.now())
        val idx = lessonItems.indexOfFirst { it.key == key }
        factory.build(key, s.meaningLang, s.acceptEnglishWhileDraft, true)?.let { updated ->
            lessonItems = lessonItems.toMutableList().also { it[idx] = updated }
            phase.value = LessonPhase.Pages(idx)
        }
    }

    override suspend fun onSessionDone() {
        service.completeLessons(lessonItems.map { it.key })
        phase.value = LessonPhase.Done(lessonItems.size)
    }
}

@Composable
fun LessonScreen(onBack: () -> Unit, onOpen: (ItemKey) -> Unit, vm: LessonViewModel = koinViewModel()) {
    val phase by vm.phase.collectAsState()
    val s = LocalStrings.current
    val speech = koinInject<SpeechService>()
    val edition = koinInject<Edition>()
    var quit by remember { mutableStateOf(false) }
    QuitDialog(quit, { quit = false }, onBack)
    Scaffold(topBar = {
        BackTopBar(s.lessons, onBack = { if (phase is LessonPhase.Quiz) quit = true else onBack() }) {
            (phase as? LessonPhase.Pages)?.let { p -> vm.lessonItems[p.index].let { ReportButton(ReportSubject(it.display, it.key.raw)) } }
        }
    }) { pad ->
        Box(Modifier.padding(pad)) {
            when (val p = phase) {
                LessonPhase.Loading -> Loading()
                is LessonPhase.Pages -> {
                    val item = vm.lessonItems[p.index]
                    Column(Modifier.fillMaxSize()) {
                        LinearProgressIndicator(progress = { (p.index + 1f) / vm.lessonItems.size }, modifier = Modifier.fillMaxWidth())
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ItemTile(item.display, item.type, size = 88.dp)
                                Column(Modifier.padding(start = 16.dp)) {
                                    Text(s.itemType(item.type), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(s.lessonProgress(p.index + 1, vm.lessonItems.size), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            item.furigana?.let { dev.laxa.mojimichi.ui.components.FuriganaText(it, fontSize = 36.sp) }
                            ItemDetails(item, onOpen, onSpeak = speech::speak, onSaveMnemonic = { kind, text -> vm.saveMnemonic(item.key, kind, text) })
                        }
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { vm.page(p.index - 1) }, enabled = p.index > 0) { Text(s.back) }
                            Box(Modifier.weight(1f))
                            if (p.index < vm.lessonItems.lastIndex) {
                                Button(onClick = { vm.page(p.index + 1) }) { Text(s.next) }
                            } else {
                                Button(onClick = vm::startQuiz) { Text(s.startQuiz) }
                            }
                        }
                    }
                }
                LessonPhase.Quiz -> {
                    val ui by vm.quiz.collectAsState()
                    QuizPane(ui, vm.input, { vm.input = it }, vm::submit, vm::undo, { LazyDetails(it, onOpen) }, showDetailsByDefault = true)
                }
                is LessonPhase.Done -> if (p.count == 0) {
                    EmptyState(s.noLessons) { Button(onClick = onBack) { Text(s.done) } }
                } else {
                    LaunchedEffect(Unit) { edition.onStudyBreak() }
                    SummaryPane(s.done, listOf(s.lessonsDone(p.count)), emptyList(), onOpen, onBack)
                }
            }
        }
    }
}

// ====================================================================== reviews and practice

data class ReviewArgs(val practice: String?, val listId: Long, val level: Int)

class ReviewViewModel(
    private val args: ReviewArgs,
    private val service: StudyService,
    private val factory: StudyItemFactory,
    private val settings: SettingsRepository,
    private val study: StudyRepository,
    clock: AppClock,
) : QuizViewModel(clock) {
    val loaded = MutableStateFlow(false)
    private val correct = mutableListOf<ItemKey>()
    private val wrong = mutableListOf<ItemKey>()
    val summary = MutableStateFlow<Pair<Int, List<StudyItem>>?>(null)
    private val practice get() = args.practice != null

    init {
        viewModelScope.launch {
            val s = settings.current()
            val keys = when (args.practice) {
                null -> service.dueCards(Skill.Recognition).take(SESSION_SIZE).map { it.key }
                Practice.MISTAKES -> study.logsSince(clock.now() - 2 * DAY_MS).filter { it.grade == 1 }.map { it.key }.distinct()
                Practice.LEECHES -> study.leeches().map { it.key }
                Practice.LIST -> study.listItems(args.listId)
                Practice.LEVEL -> service.path().level(args.level).map { it.key }.filter { study.card(it)?.stability != null }
                else -> emptyList()
            }
            val list = factory.buildAll(keys.take(SESSION_SIZE), s, details = false)
            startSession(list, if (practice) SessionMode.LessonQuiz else SessionMode.Review)
            loaded.value = true
        }
    }

    override suspend fun onItemFinished(key: ItemKey, tally: ItemTally, durationMs: Long) {
        if (tally.anyWrong) wrong += key else correct += key
        if (!practice) service.submitReview(key, Skill.Recognition, tally.meaningWrong, tally.readingWrong, durationMs)
    }

    override suspend fun onSessionDone() {
        val total = correct.size + wrong.size
        summary.value = (if (total == 0) 100 else correct.size * 100 / total) to wrong.mapNotNull { items[it] }
    }

    fun finishEarly() {
        viewModelScope.launch { onSessionDone() }
    }

    companion object {
        const val SESSION_SIZE = 100
    }
}

@Composable
fun ReviewScreen(args: ReviewArgs, onBack: () -> Unit, onOpen: (ItemKey) -> Unit, vm: ReviewViewModel = koinViewModel { parametersOf(args) }) {
    val loaded by vm.loaded.collectAsState()
    val summary by vm.summary.collectAsState()
    val ui by vm.quiz.collectAsState()
    val s = LocalStrings.current
    val edition = koinInject<Edition>()
    var quit by remember { mutableStateOf(false) }
    QuitDialog(quit, { quit = false }) { quit = false; vm.finishEarly() }
    Scaffold(topBar = { BackTopBar(if (args.practice == null) s.reviews else s.extraStudy, onBack = { if (summary == null && ui.total > 0) quit = true else onBack() }) }) { pad ->
        Box(Modifier.padding(pad)) {
            val sum = summary
            when {
                !loaded -> Loading()
                sum != null -> {
                    LaunchedEffect(Unit) { edition.onStudyBreak() }
                    SummaryPane(
                        s.sessionSummary,
                        listOf(s.itemsReviewed(ui.finished), s.accuracy(sum.first)),
                        sum.second,
                        onOpen,
                        onBack,
                    )
                }
                ui.total == 0 -> EmptyState(s.noReviews) { Button(onClick = onBack) { Text(s.done) } }
                else -> QuizPane(ui, vm.input, { vm.input = it }, vm::submit, vm::undo, { LazyDetails(it, onOpen) })
            }
        }
    }
}

// ====================================================================== level exams

sealed interface ExamPhase {
    data object Loading : ExamPhase
    data class Intro(val availability: ExamAvailability, val retryAt: Long?) : ExamPhase
    data object Running : ExamPhase
    data class Result(val result: ExamResult, val verify: Int) : ExamPhase
}

class ExamViewModel(
    private val level: Int,
    private val service: StudyService,
    private val factory: StudyItemFactory,
    private val settings: SettingsRepository,
    private val study: StudyRepository,
    clock: AppClock,
) : QuizViewModel(clock) {
    val phase = MutableStateFlow<ExamPhase>(ExamPhase.Loading)
    var current: AppSettings = AppSettings()
        private set
    private var exam: LevelExam? = null
    private var seconds: Int? = null
    override val secondsPerQuestion get() = seconds
    override val autoAdvanceCorrect = true

    init {
        viewModelScope.launch {
            current = settings.current()
            seconds = current.examSeconds.takeIf { it > 0 }
            phase.value = ExamPhase.Intro(service.examAvailability(level), study.levelSkip(level)?.nextAttemptAt)
        }
    }

    fun begin() = viewModelScope.launch {
        phase.value = ExamPhase.Loading
        val e = service.buildExam(level)
        exam = e
        startSession(factory.buildAll(e.items, current, details = false), SessionMode.Exam, keepPairsTogether = true)
        phase.value = ExamPhase.Running
    }

    override suspend fun onSessionDone() {
        val e = exam ?: return
        val answers = e.items.map { ExamAnswer(it, session?.tally(it)?.anyWrong == false && session?.tally(it)?.meaningDone == true) }
        val result = service.applyExam(e, answers)
        phase.value = ExamPhase.Result(result, if (result.passed) e.untestedWords.size else 0)
    }
}

@Composable
fun ExamScreen(level: Int, onBack: () -> Unit, onOpen: (ItemKey) -> Unit, vm: ExamViewModel = koinViewModel { parametersOf(level) }) {
    val phase by vm.phase.collectAsState()
    val ui by vm.quiz.collectAsState()
    val s = LocalStrings.current
    val clock = koinInject<AppClock>()
    var quit by remember { mutableStateOf(false) }
    QuitDialog(quit, { quit = false }, onBack)
    Scaffold(topBar = { BackTopBar(s.examTitle(level), onBack = { if (phase is ExamPhase.Running) quit = true else onBack() }) }) { pad ->
        Box(Modifier.padding(pad)) {
            when (val p = phase) {
                ExamPhase.Loading -> Loading()
                is ExamPhase.Intro -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(s.examTitle(level), style = MaterialTheme.typography.headlineMedium)
                    Text(s.examIntro, style = MaterialTheme.typography.bodyLarge)
                    (s.examRules + listOfNotNull(
                        vm.current.examSeconds.takeIf { it > 0 }?.let(s::examTimeRule),
                        s.examPassRule(vm.current.examPassPercent),
                    )).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
                    when (p.availability) {
                        ExamAvailability.Available -> Button(onClick = { vm.begin() }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) { Text(s.examStart) }
                        ExamAvailability.CoolingDown -> Text(s.examCoolingDown(relativeTime(p.retryAt ?: 0, clock.now(), s)), color = MaterialTheme.colorScheme.error)
                        ExamAvailability.AlreadyPassed -> Text(s.examAlreadyPassed, color = MaterialTheme.colorScheme.primary)
                        ExamAvailability.NotAhead -> Text(s.examAlreadyPassed)
                    }
                }
                ExamPhase.Running -> QuizPane(ui, vm.input, { vm.input = it }, vm::submit, {}, { }, exam = true)
                is ExamPhase.Result -> SummaryPane(
                    title = if (p.result.passed) s.examPassed else s.examFailed,
                    lines = buildList {
                        add(s.examScore(percent(p.result.kanjiScore), percent(p.result.wordScore)))
                        if (p.result.passed) {
                            if (p.result.wrong.isNotEmpty()) add(s.examToLessons(p.result.wrong.size))
                            if (p.verify > 0) add(s.examToVerify(p.verify))
                        } else {
                            add(s.examRetry(s.inDays(1)))
                        }
                    },
                    wrong = emptyList(),
                    onOpen = onOpen,
                    onDone = onBack,
                )
            }
        }
    }
}

// ====================================================================== placement

sealed interface PlacementPhase {
    data object Intro : PlacementPhase
    data object Loading : PlacementPhase
    data object Running : PlacementPhase
    data class Result(val level: Int) : PlacementPhase
}

class PlacementViewModel(
    private val service: StudyService,
    private val factory: StudyItemFactory,
    private val settings: SettingsRepository,
    clock: AppClock,
) : QuizViewModel(clock) {
    val phase = MutableStateFlow<PlacementPhase>(PlacementPhase.Intro)
    private var test: PlacementTest? = null
    private var level = 0
    private var round: List<ItemKey> = emptyList()
    override val secondsPerQuestion: Int? get() = 30
    override val autoAdvanceCorrect = true

    init {
        viewModelScope.launch { settings.update { it.copy(pendingPlacement = false) } }
    }

    fun begin() = viewModelScope.launch {
        test = PlacementTest(service.path())
        nextRound()
    }

    private suspend fun nextRound() {
        val t = test ?: return
        val lv = t.nextLevel()
        if (lv == null) {
            val estimate = t.estimatedLevel()
            service.recordPlacement(estimate)
            phase.value = PlacementPhase.Result(estimate)
            return
        }
        phase.value = PlacementPhase.Loading
        level = lv
        round = t.sample(lv)
        startSession(factory.buildAll(round, settings.current(), details = false), SessionMode.Exam, keepPairsTogether = true)
        phase.value = PlacementPhase.Running
    }

    override suspend fun onSessionDone() {
        val correct = round.count { session?.tally(it)?.anyWrong == false }
        test?.record(level, correct, round.size)
        nextRound()
    }
}

@Composable
fun PlacementScreen(onBack: () -> Unit, onExam: (Int) -> Unit, vm: PlacementViewModel = koinViewModel()) {
    val phase by vm.phase.collectAsState()
    val ui by vm.quiz.collectAsState()
    val s = LocalStrings.current
    val settings = koinInject<SettingsRepository>()
    val current by settings.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    Scaffold(topBar = { BackTopBar(s.placementTest, onBack) }) { pad ->
        Box(Modifier.padding(pad)) {
            when (val p = phase) {
                PlacementPhase.Intro -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.placementTest, style = MaterialTheme.typography.headlineMedium)
                    Text(s.placementIntro, style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { vm.begin() }, modifier = Modifier.fillMaxWidth()) { Text(s.start) }
                }
                PlacementPhase.Loading -> Loading()
                PlacementPhase.Running -> QuizPane(ui, vm.input, { vm.input = it }, vm::submit, {}, { }, exam = true)
                is PlacementPhase.Result -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(s.placementResult(p.level), style = MaterialTheme.typography.headlineMedium)
                    val from = current?.currentLevel ?: 1
                    if (p.level > from) {
                        Button(onClick = { onExam(from) }, modifier = Modifier.fillMaxWidth()) { Text(s.placementStartThere) }
                    }
                    OutlinedButton(onClick = { scope.launch { onBack() } }, modifier = Modifier.fillMaxWidth()) { Text(s.placementStartAtOne) }
                }
            }
        }
    }
}

// ====================================================================== "I know this"

class ItemCheckViewModel(
    private val key: ItemKey,
    private val service: StudyService,
    private val factory: StudyItemFactory,
    private val settings: SettingsRepository,
    clock: AppClock,
) : QuizViewModel(clock) {
    val result = MutableStateFlow<Boolean?>(null)
    val ready = MutableStateFlow(false)
    override val autoAdvanceCorrect = true
    private var seconds: Int? = null
    override val secondsPerQuestion get() = seconds

    init {
        viewModelScope.launch {
            val s = settings.current()
            seconds = s.examSeconds.takeIf { it > 0 }
            startSession(listOfNotNull(factory.build(key, s.meaningLang, s.acceptEnglishWhileDraft, false)), SessionMode.Exam, keepPairsTogether = true)
            ready.value = true
        }
    }

    override suspend fun onSessionDone() {
        val ok = session?.tally(key)?.anyWrong == false
        service.applyItemCheck(key, ok)
        result.value = ok
    }
}

@Composable
fun ItemCheckScreen(key: ItemKey, onBack: () -> Unit, vm: ItemCheckViewModel = koinViewModel { parametersOf(key) }) {
    val ready by vm.ready.collectAsState()
    val result by vm.result.collectAsState()
    val ui by vm.quiz.collectAsState()
    val s = LocalStrings.current
    Scaffold(topBar = { BackTopBar(s.itemCheckTitle, onBack) }) { pad ->
        Box(Modifier.padding(pad)) {
            when {
                !ready -> Loading()
                result != null -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    JText(key.text, fontSize = 64.sp)
                    Text(if (result == true) s.itemCheckPassed else s.itemCheckFailed, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
                    Button(onClick = onBack) { Text(s.done) }
                }
                else -> QuizPane(ui, vm.input, { vm.input = it }, vm::submit, {}, { }, exam = true)
            }
        }
    }
}
