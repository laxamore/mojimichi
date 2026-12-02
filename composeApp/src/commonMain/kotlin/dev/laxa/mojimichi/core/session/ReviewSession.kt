package dev.laxa.mojimichi.core.session

import dev.laxa.mojimichi.core.answer.AnswerChecker
import dev.laxa.mojimichi.core.answer.MeaningAnswers
import dev.laxa.mojimichi.core.answer.ReadingAnswers
import dev.laxa.mojimichi.core.answer.Verdict
import dev.laxa.mojimichi.core.model.ItemKey
import dev.laxa.mojimichi.core.model.QuestionKind
import kotlin.random.Random

/** What a session needs to ask about one item. */
data class Prompt(
    val key: ItemKey,
    val meanings: MeaningAnswers,
    /** Null for items without a reading question (components). */
    val readings: ReadingAnswers?,
)

data class Question(val key: ItemKey, val kind: QuestionKind)

/** Per-item tally while a session runs. */
data class ItemTally(
    val meaningDone: Boolean = false,
    val readingDone: Boolean = false,
    val meaningWrong: Int = 0,
    val readingWrong: Int = 0,
    val shakes: Int = 0,
    val startedAt: Long = 0,
) {
    fun complete(hasReading: Boolean) = meaningDone && (readingDone || !hasReading)
    val anyWrong get() = meaningWrong > 0 || readingWrong > 0
}

enum class SessionMode {
    /** Lesson quiz: wrong answers are asked again until right; nothing is graded. */
    LessonQuiz,

    /** Normal reviews: wrong answers come back later in the session; graded when both parts are right. */
    Review,

    /** Exams and checks: one attempt per question, one shake at most, no undo, no typo tolerance on readings. */
    Exam,
}

/** The answer to the last question, as shown to the learner. */
data class Feedback(val question: Question, val input: String, val verdict: Verdict, val itemFinished: Boolean)

/**
 * Drives a review, lesson quiz or exam: the queue of meaning / reading questions, checking,
 * re-asking, undo, and which items are finished.
 */
class ReviewSession(
    prompts: List<Prompt>,
    val mode: SessionMode,
    private val random: Random = Random.Default,
    private val now: () -> Long,
    /** When true, both questions of an item are asked one after the other. */
    private val keepPairsTogether: Boolean = false,
) {
    private val promptsByKey = prompts.associateBy { it.key }
    private val queue = ArrayDeque<Question>()
    private val tallies = mutableMapOf<ItemKey, ItemTally>()
    private val finishedOrder = mutableListOf<ItemKey>()
    private var undoState: Triple<List<Question>, Map<ItemKey, ItemTally>, List<ItemKey>>? = null

    val total = prompts.size
    val finished: List<ItemKey> get() = finishedOrder
    val current: Question? get() = queue.firstOrNull()
    val isDone get() = queue.isEmpty()
    fun prompt(key: ItemKey) = promptsByKey.getValue(key)
    fun tally(key: ItemKey) = tallies[key] ?: ItemTally()
    val canUndo get() = mode != SessionMode.Exam && undoState != null

    init {
        val questions = prompts.flatMap { p ->
            listOfNotNull(Question(p.key, QuestionKind.Meaning), p.readings?.let { Question(p.key, QuestionKind.Reading) })
        }
        if (keepPairsTogether) {
            prompts.shuffled(random).forEach { p -> questions.filter { it.key == p.key }.shuffled(random).forEach(queue::addLast) }
        } else {
            questions.shuffled(random).forEach(queue::addLast)
        }
    }

    /** Checks [input] for the current question and advances the queue. */
    fun answer(input: String): Feedback {
        val q = requireNotNull(current) { "session finished" }
        val p = prompt(q.key)
        val before = tallies[q.key] ?: ItemTally(startedAt = now())
        val verdict = when (q.kind) {
            QuestionKind.Meaning -> AnswerChecker.checkMeaning(input, p.meanings, allowTypos = true)
            QuestionKind.Reading -> AnswerChecker.checkReading(input, p.readings!!)
        }
        return settle(q, p, before, input, verdict)
    }

    /** The current question counts as wrong (an exam question whose time ran out). */
    fun forfeit(): Feedback {
        val q = requireNotNull(current) { "session finished" }
        return settle(q, prompt(q.key), tallies[q.key] ?: ItemTally(startedAt = now()), "", Verdict.Wrong)
    }

    private fun settle(q: Question, p: Prompt, before: ItemTally, input: String, verdict: Verdict): Feedback {

        if (verdict is Verdict.Shake) {
            // Exams allow one shake per item; after that a reading shake counts as wrong.
            if (mode != SessionMode.Exam || before.shakes == 0) {
                tallies[q.key] = before.copy(shakes = before.shakes + 1)
                return Feedback(q, input, verdict, itemFinished = false)
            }
        }
        undoState = Triple(queue.toList(), tallies.toMap(), finishedOrder.toList())
        queue.removeFirst()

        val correct = verdict is Verdict.Correct
        var t = before
        t = when (q.kind) {
            QuestionKind.Meaning -> if (correct) t.copy(meaningDone = true) else t.copy(meaningWrong = t.meaningWrong + 1)
            QuestionKind.Reading -> if (correct) t.copy(readingDone = true) else t.copy(readingWrong = t.readingWrong + 1)
        }
        if (!correct) {
            if (mode == SessionMode.Exam) {
                // One attempt: the question is settled as wrong.
                t = when (q.kind) {
                    QuestionKind.Meaning -> t.copy(meaningDone = true)
                    QuestionKind.Reading -> t.copy(readingDone = true)
                }
            } else {
                // Ask again a few questions later.
                val position = minOf(queue.size, 3 + random.nextInt(4))
                queue.add(position, q)
            }
        }
        tallies[q.key] = t
        val itemFinished = t.complete(p.readings != null)
        if (itemFinished && q.key !in finishedOrder) finishedOrder += q.key
        return Feedback(q, input, if (mode == SessionMode.Exam && verdict is Verdict.Shake) Verdict.Wrong else verdict, itemFinished)
    }

    /** Takes back the last answer (a typo): the question is asked again as if never answered. */
    fun undo(): Boolean {
        val state = undoState ?: return false
        if (mode == SessionMode.Exam) return false
        queue.clear()
        queue.addAll(state.first)
        tallies.clear()
        tallies.putAll(state.second)
        finishedOrder.clear()
        finishedOrder.addAll(state.third)
        undoState = null
        return true
    }

    /** Lets the next answer be undone only until another question is answered. */
    fun clearUndo() {
        undoState = null
    }

    /** Correctness of a finished item: both parts right the first time. */
    fun firstTryCorrect(key: ItemKey): Boolean = !tally(key).anyWrong
}
