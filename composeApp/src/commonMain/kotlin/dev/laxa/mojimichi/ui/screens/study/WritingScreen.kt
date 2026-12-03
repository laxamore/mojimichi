package dev.laxa.mojimichi.ui.screens.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.Skill
import dev.laxa.mojimichi.core.stroke.Pt
import dev.laxa.mojimichi.core.stroke.ReferenceStroke
import dev.laxa.mojimichi.core.stroke.StrokeMatcher
import dev.laxa.mojimichi.core.stroke.StrokeResult
import dev.laxa.mojimichi.data.dict.DictionaryRepository
import dev.laxa.mojimichi.data.user.SettingsRepository
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.StudyService
import dev.laxa.mojimichi.ui.components.BackTopBar
import dev.laxa.mojimichi.ui.components.EmptyState
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.Loading
import dev.laxa.mojimichi.ui.components.WritingCanvas
import dev.laxa.mojimichi.ui.components.WritingGuide
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

data class WritingTask(val literal: String, val guide: WritingGuide, val prompt: String, val reading: String?, val strokes: List<ReferenceStroke>)

data class WritingUi(
    val loading: Boolean = true,
    val tasks: List<WritingTask> = emptyList(),
    val index: Int = 0,
    val accepted: Int = 0,
    val misses: Int = 0,
    val missesOnStroke: Int = 0,
    val revealed: Boolean = false,
    val revealIndex: Int? = null,
    val flashWrong: List<Pt>? = null,
    val message: StrokeResult? = null,
    val finishedTask: Boolean = false,
    val done: Boolean = false,
    /** Freehand: the learner's own points for each accepted stroke, shown instead of the model. */
    val freehand: Boolean = false,
    val drawn: List<List<Pt>> = emptyList(),
) {
    val task get() = tasks.getOrNull(index)
}

data class WritingArgs(val mode: String, val literal: String)

/**
 * Writing practice: "lessons" (trace, then from memory), "reviews" (from memory, graded by
 * stroke mistakes) or "practice" of one kanji (trace, guided, memory; not scheduled).
 */
class WritingViewModel(
    private val args: WritingArgs,
    private val dict: DictionaryRepository,
    private val service: StudyService,
    private val settings: SettingsRepository,
    private val study: dev.laxa.mojimichi.data.user.StudyRepository,
    private val clock: AppClock,
) : ViewModel() {
    val ui = MutableStateFlow(WritingUi())
    private var matcher = StrokeMatcher()
    private var started = 0L

    init {
        viewModelScope.launch {
            val s = settings.current()
            matcher = StrokeMatcher(s.writingStrictness)
            val literals = when (args.mode) {
                "lessons" -> service.nextWritingLessonBatch().map { it.key.text }
                "reviews" -> service.dueCards(Skill.Writing).take(50).map { it.key.text }
                else -> listOf(args.literal)
            }
            val tasks = literals.flatMap { lit ->
                val k = dict.kanji(lit) ?: return@flatMap emptyList()
                val strokes = dict.strokes(lit).map { ReferenceStroke.parse(it.index, it.type, it.path) }
                if (strokes.isEmpty()) return@flatMap emptyList()
                val prompt = k.meaningsIn(s.meaningLang).take(3).joinToString(", ")
                val guides = when (args.mode) {
                    "lessons" -> listOf(WritingGuide.Trace, WritingGuide.Memory)
                    "reviews" -> listOf(WritingGuide.Memory)
                    else -> listOf(WritingGuide.Trace, WritingGuide.Guided, WritingGuide.Memory)
                }
                guides.map { WritingTask(lit, it, prompt, k.primaryReading, strokes) }
            }
            started = clock.now()
            ui.value = WritingUi(loading = false, tasks = tasks, done = tasks.isEmpty(), freehand = s.writingFreehand)
        }
    }

    fun onStroke(points: List<Pt>) {
        val st = ui.value
        val task = st.task ?: return
        if (st.finishedTask || st.accepted >= task.strokes.size) return
        val expected = task.strokes[st.accepted]
        when (val r = matcher.check(points, expected, task.strokes.drop(st.accepted + 1))) {
            StrokeResult.Correct -> {
                val accepted = st.accepted + 1
                ui.value = st.copy(
                    accepted = accepted, missesOnStroke = 0, flashWrong = null, message = null, revealIndex = null,
                    finishedTask = accepted == task.strokes.size, drawn = st.drawn + listOf(points),
                )
                if (accepted == task.strokes.size) onTaskFinished()
            }
            StrokeResult.TooShort -> ui.value = st.copy(message = r)
            else -> {
                val missesOnStroke = st.missesOnStroke + 1
                ui.value = st.copy(misses = st.misses + 1, missesOnStroke = missesOnStroke, flashWrong = points, message = r)
                viewModelScope.launch {
                    delay(700)
                    ui.update { it.copy(flashWrong = null) }
                }
            }
        }
    }

    /** Shows the next stroke (counts as revealing the answer in reviews). */
    fun reveal() = ui.update { it.copy(revealed = true, revealIndex = it.accepted, misses = it.misses + 1) }

    private fun onTaskFinished() {
        val st = ui.value
        val task = st.task ?: return
        val lastForLiteral = st.tasks.drop(st.index + 1).none { it.literal == task.literal }
        if (!lastForLiteral) return
        viewModelScope.launch {
            when (args.mode) {
                "lessons" -> service.completeLessons(listOf(ItemKey.kanji(task.literal)), Skill.Writing)
                "reviews" -> service.submitWriting(ItemKey.kanji(task.literal), st.misses, st.revealed, clock.now() - started)
            }
        }
    }

    fun next() {
        started = clock.now()
        ui.update { st ->
            val nextIndex = st.index + 1
            val sameLiteral = st.tasks.getOrNull(nextIndex)?.literal == st.task?.literal
            if (nextIndex >= st.tasks.size) st.copy(done = true)
            else WritingUi(
                loading = false, tasks = st.tasks, index = nextIndex,
                misses = if (sameLiteral) st.misses else 0, revealed = if (sameLiteral) st.revealed else false, freehand = st.freehand,
            )
        }
    }

    fun restart() = ui.update { WritingUi(loading = false, tasks = it.tasks, index = it.index, misses = it.misses, revealed = it.revealed, freehand = it.freehand) }
}

@Composable
fun WritingScreen(args: WritingArgs, onBack: () -> Unit, vm: WritingViewModel = koinViewModel { parametersOf(args) }) {
    val st by vm.ui.collectAsState()
    val s = LocalStrings.current
    Scaffold(topBar = { BackTopBar(s.writingTitle, onBack) }) { pad ->
        Box(Modifier.padding(pad)) {
            val task = st.task
            when {
                st.loading -> Loading()
                st.done || task == null -> EmptyState(if (st.tasks.isEmpty()) s.noReviews else s.done) { Button(onClick = onBack) { Text(s.done) } }
                else -> Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LinearProgressIndicator(progress = { (st.index + 1f) / st.tasks.size }, modifier = Modifier.fillMaxWidth())
                    Text(
                        when (task.guide) {
                            WritingGuide.Trace -> s.trace
                            WritingGuide.Guided -> s.guided
                            WritingGuide.Memory -> s.fromMemory
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(task.prompt, style = MaterialTheme.typography.titleLarge)
                    task.reading?.let { JText(it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    WritingCanvas(
                        strokes = task.strokes,
                        accepted = st.accepted,
                        guide = task.guide,
                        hintIndex = if (st.missesOnStroke >= 2 && !st.finishedTask) st.accepted else null,
                        flashWrong = st.flashWrong,
                        onStroke = vm::onStroke,
                        revealIndex = st.revealIndex,
                        // Freehand only applies when writing from memory; tracing and guided writing
                        // keep redrawing accepted strokes as the model, which is the point of them.
                        drawn = st.drawn.takeIf { st.freehand && task.guide == WritingGuide.Memory },
                        modifier = Modifier.widthIn(max = 420.dp),
                    )
                    Text(
                        when (st.message) {
                            StrokeResult.WrongDirection -> s.wrongDirection
                            is StrokeResult.WrongOrder -> s.wrongOrder
                            StrokeResult.WrongShape -> s.wrongShape
                            StrokeResult.TooShort -> s.tooShort
                            else -> s.strokeOf((st.accepted + 1).coerceAtMost(task.strokes.size), task.strokes.size)
                        },
                        color = if (st.message == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                    if (st.finishedTask) {
                        Text(s.writingResult(st.misses), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Button(onClick = vm::next, modifier = Modifier.fillMaxWidth()) { Text(s.next) }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = vm::reveal) { Text(s.showAnswer) }
                            OutlinedButton(onClick = vm::restart) { Text(s.clear) }
                        }
                    }
                    Text(s.endingsNotChecked, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
