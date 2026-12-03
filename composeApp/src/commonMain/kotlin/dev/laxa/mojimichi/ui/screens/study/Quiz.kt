package dev.laxa.mojimichi.ui.screens.study

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.laxa.mojimichi.core.answer.ShakeReason
import dev.laxa.mojimichi.core.answer.Verdict
import dev.laxa.mojimichi.core.kana.Romaji
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.QuestionKind
import dev.laxa.mojimichi.core.session.Feedback
import dev.laxa.mojimichi.core.session.ItemTally
import dev.laxa.mojimichi.core.session.Question
import dev.laxa.mojimichi.core.session.ReviewSession
import dev.laxa.mojimichi.core.session.SessionMode
import dev.laxa.mojimichi.study.AppClock
import dev.laxa.mojimichi.study.StudyItem
import dev.laxa.mojimichi.ui.components.AnswerField
import dev.laxa.mojimichi.ui.components.JText
import dev.laxa.mojimichi.ui.components.ReadingTypeBadge
import dev.laxa.mojimichi.ui.components.ReportButton
import dev.laxa.mojimichi.ui.components.ReportSubject
import dev.laxa.mojimichi.ui.i18n.LocalStrings
import dev.laxa.mojimichi.ui.theme.Studio
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Snapshot of a running quiz, rendered by [QuizPane]. */
data class QuizUi(
    val question: Question? = null,
    val item: StudyItem? = null,
    val feedback: Feedback? = null,
    val shake: ShakeReason? = null,
    val finished: Int = 0,
    val total: Int = 0,
    val canUndo: Boolean = false,
    val secondsLeft: Int? = null,
    val done: Boolean = false,
    val shakeCount: Int = 0,
)

/**
 * Shared engine for reviews, lesson quizzes, exams and the placement test: owns the
 * [ReviewSession], the typed input and the optional per-question timer.
 */
abstract class QuizViewModel(protected val clock: AppClock) : ViewModel() {
    protected var session: ReviewSession? = null
    protected val items = mutableMapOf<ItemKey, StudyItem>()
    private val _quiz = MutableStateFlow(QuizUi())
    val quiz: StateFlow<QuizUi> = _quiz
    var input by mutableStateOf(TextFieldValue())
    private var timerJob: Job? = null
    protected open val secondsPerQuestion: Int? = null
    private val itemStartedAt = mutableMapOf<ItemKey, Long>()

    protected fun startSession(list: List<StudyItem>, mode: SessionMode, keepPairsTogether: Boolean = false) {
        items.clear()
        list.forEach { items[it.key] = it }
        session = ReviewSession(list.map { it.prompt }, mode, now = clock::now, keepPairsTogether = keepPairsTogether)
        publish()
        restartTimer()
    }

    protected fun publish(feedback: Feedback? = null, shake: ShakeReason? = null) {
        val s = session ?: return
        val q = s.current
        _quiz.value = QuizUi(
            question = if (feedback != null) feedback.question else q,
            item = (feedback?.question ?: q)?.let { items[it.key] },
            feedback = feedback,
            shake = shake,
            finished = s.finished.size,
            total = s.total,
            canUndo = feedback != null && s.canUndo && feedback.verdict !is Verdict.Correct,
            secondsLeft = _quiz.value.secondsLeft,
            done = s.isDone && feedback == null,
            shakeCount = _quiz.value.shakeCount + if (shake != null) 1 else 0,
        )
    }

    /** Enter: answers the question, or moves on when feedback is showing. */
    fun submit() {
        val s = session ?: return
        if (_quiz.value.feedback != null) {
            next()
            return
        }
        val q = s.current ?: return
        itemStartedAt.getOrPut(q.key) { clock.now() }
        if (q.kind == QuestionKind.Reading) {
            // A final "n" stays Latin while typing (it may start な); on submit it is ん.
            val done = Romaji.convert(input.text, final = true)
            if (done != input.text) input = TextFieldValue(done, TextRange(done.length))
        }
        val fb = s.answer(input.text)
        if (fb.verdict is Verdict.Shake && !fb.itemFinished && s.current == q) {
            publish(shake = (fb.verdict as Verdict.Shake).reason)
            return
        }
        afterAnswer(fb)
    }

    private fun afterAnswer(fb: Feedback) {
        timerJob?.cancel()
        publish(feedback = fb)
        if (fb.itemFinished) {
            val key = fb.question.key
            val tally = session!!.tally(key)
            val duration = clock.now() - (itemStartedAt.remove(key) ?: clock.now())
            viewModelScope.launch { onItemFinished(key, tally, duration) }
        }
        if (autoAdvanceCorrect && fb.verdict is Verdict.Correct) {
            viewModelScope.launch {
                delay(600)
                if (_quiz.value.feedback === fb) next()
            }
        }
    }

    /** Exams move straight on after a correct answer, without showing details. */
    protected open val autoAdvanceCorrect: Boolean = false

    fun next() {
        input = TextFieldValue()
        publish()
        if (session?.isDone == true) {
            timerJob?.cancel()
            viewModelScope.launch { onSessionDone() }
        } else {
            restartTimer()
        }
    }

    fun undo() {
        val s = session ?: return
        if (s.undo()) {
            input = TextFieldValue(_quiz.value.feedback?.input ?: "")
            publish()
            restartTimer()
        }
    }

    private fun restartTimer() {
        timerJob?.cancel()
        val seconds = secondsPerQuestion ?: return
        val s = session ?: return
        if (s.isDone) return
        timerJob = viewModelScope.launch {
            for (left in seconds downTo 1) {
                _quiz.value = _quiz.value.copy(secondsLeft = left)
                delay(1000)
            }
            _quiz.value = _quiz.value.copy(secondsLeft = 0)
            if (_quiz.value.feedback == null && s.current != null) afterAnswer(s.forfeit())
        }
    }

    protected open suspend fun onItemFinished(key: ItemKey, tally: ItemTally, durationMs: Long) = Unit
    protected open suspend fun onSessionDone() = Unit

    override fun onCleared() {
        timerJob?.cancel()
    }
}

/** The question card, answer box and feedback for one question. */
@Composable
fun QuizPane(
    ui: QuizUi,
    input: TextFieldValue,
    onInput: (TextFieldValue) -> Unit,
    onSubmit: () -> Unit,
    onUndo: () -> Unit,
    detailsContent: @Composable (StudyItem) -> Unit,
    showDetailsByDefault: Boolean = false,
    exam: Boolean = false,
) {
    val q = ui.question ?: return
    val item = ui.item ?: return
    val s = LocalStrings.current
    val colors = Studio.colors
    val isReading = q.kind == QuestionKind.Reading
    var showDetails by remember(ui.feedback) { mutableStateOf(showDetailsByDefault && ui.feedback != null) }
    val focus = remember { FocusRequester() }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(ui.shakeCount) {
        if (ui.shakeCount > 0) {
            for (x in listOf(18f, -14f, 10f, -6f, 0f)) shake.animateTo(x, spring(stiffness = Spring.StiffnessHigh))
        }
    }
    LaunchedEffect(q, ui.feedback == null) { if (ui.feedback == null) runCatching { focus.requestFocus() } }

    val verdict = ui.feedback?.verdict
    val fieldColor = when (verdict) {
        is Verdict.Correct -> colors.correct.copy(alpha = 0.18f)
        Verdict.Wrong -> colors.wrong.copy(alpha = 0.18f)
        else -> MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LinearProgressIndicator(
            progress = { if (ui.total == 0) 0f else ui.finished.toFloat() / ui.total },
            modifier = Modifier.fillMaxWidth().height(4.dp),
        )
        Box(
            Modifier.fillMaxWidth().weight(0.9f).background(colors.forType(item.type)),
            contentAlignment = Alignment.Center,
        ) {
            JText(
                item.display,
                fontSize = when {
                    item.display.length <= 1 -> 96.sp
                    item.display.length <= 3 -> 64.sp
                    item.display.length <= 6 -> 44.sp
                    else -> 32.sp
                },
                color = colors.onItem,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
            Text(
                "${ui.finished}/${ui.total}" + (ui.secondsLeft?.let { "   ⏱ ${s.examSecondsLeft(it)}" } ?: ""),
                Modifier.align(Alignment.TopEnd).padding(12.dp),
                color = colors.onItem.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Box(
            Modifier.fillMaxWidth().background(if (isReading) colors.readingQuestion else colors.meaningQuestion).padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (isReading) s.readingQuestion(item.type) else s.meaningQuestion(item.type),
                    color = if (isReading) colors.onQuestion else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                )
                // Kanji have several readings: say which one is wanted before the learner answers.
                if (isReading && item.readingType != null) ReadingTypeBadge(item.readingType, Modifier.padding(start = 10.dp))
            }
        }
        // Another course word is written the same way: hint which one is meant by its word type,
        // never by a reading or meaning (both words are quizzed).
        item.twin?.pos?.let { pos ->
            JText(
                s.twinCuePos(s.pos(pos)),
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Column(Modifier.fillMaxWidth().weight(1.6f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            AnswerField(
                value = input,
                onValueChange = { if (ui.feedback == null) onInput(it) },
                reading = isReading,
                placeholder = when {
                    !isReading -> s.answerHint
                    item.readingType != null -> s.readingHintFor(item.readingType)
                    else -> s.readingHint
                },
                onSubmit = onSubmit,
                containerColor = fieldColor,
                focusRequester = focus,
                modifier = Modifier.graphicsLayer { translationX = shake.value },
            )
            ui.shake?.let { reason ->
                Text(
                    when (reason) {
                        ShakeReason.OtherReading -> s.shakeOtherReading(item.readingType)
                        ShakeReason.KanaInMeaning -> s.shakeKanaInMeaning
                        ShakeReason.LatinInReading -> s.shakeLatin
                        ShakeReason.OtherWord -> s.shakeOtherWord(item.display)
                        ShakeReason.Empty -> s.shakeEmpty
                    },
                    color = colors.shake,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (verdict != null) {
                val (label, color) = when (verdict) {
                    is Verdict.Correct -> (if (verdict.exact) s.correct else s.typoForgiven) to colors.correct
                    else -> s.incorrect to colors.wrong
                }
                Text(label, color = color, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp))
                if (verdict !is Verdict.Correct && !exam) {
                    Text(s.answerWas, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    JText(
                        if (isReading) item.prompt.readings?.accepted?.joinToString("、").orEmpty() else item.meanings.joinToString(", "),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ui.canUndo) OutlinedButton(onClick = onUndo) { Text(s.iMadeATypo) }
                    if (!exam) TextButton(onClick = { showDetails = !showDetails }) { Text(if (showDetails) s.hideDetails else s.showDetails) }
                    Box(Modifier.weight(1f))
                    // Only once answered, and never in exams: reporting must not become a way to peek.
                    if (!exam) ReportButton(ReportSubject(item.display, item.key.raw))
                    Button(onClick = onSubmit) { Text(s.next) }
                }
                if (showDetails) detailsContent(item)
            } else {
                Button(onClick = onSubmit, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(s.submit) }
            }
        }
    }
}

@Composable
fun SummaryPane(title: String, lines: List<String>, wrong: List<StudyItem>, onOpen: (ItemKey) -> Unit, onDone: () -> Unit, extra: @Composable () -> Unit = {}) {
    val s = LocalStrings.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
        extra()
        if (wrong.isNotEmpty()) {
            Text(s.wrongItems, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
            wrong.forEach { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    dev.laxa.mojimichi.ui.components.ItemTile(item.display, item.type, size = 40.dp, onClick = { onOpen(item.key) })
                    Text(item.meanings.take(2).joinToString(", "), Modifier.padding(start = 12.dp))
                }
            }
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) { Text(s.done) }
    }
}
