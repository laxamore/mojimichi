package dev.laxa.mojimichi.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.laxa.mojimichi.core.stroke.Pt
import dev.laxa.mojimichi.core.stroke.ReferenceStroke
import dev.laxa.mojimichi.core.stroke.StrokeMath
import kotlinx.coroutines.delay

fun ReferenceStroke.toPath(scale: Float): Path = Path().apply {
    val first = segments.firstOrNull() ?: return@apply
    moveTo(first.p0.x * scale, first.p0.y * scale)
    segments.forEach { cubicTo(it.c1.x * scale, it.c1.y * scale, it.c2.x * scale, it.c2.y * scale, it.p3.x * scale, it.p3.y * scale) }
}

private fun DrawScope.gridLines(color: Color) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
    drawLine(color, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), strokeWidth = 1.5f, pathEffect = dash)
    drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1.5f, pathEffect = dash)
}

/** Animated stroke order: strokes are drawn one after another, then the animation repeats. */
@Composable
fun StrokeOrderAnimation(strokes: List<ReferenceStroke>, modifier: Modifier = Modifier, loop: Boolean = true) {
    val progress = remember(strokes) { Animatable(0f) }
    LaunchedEffect(strokes) {
        while (true) {
            progress.snapTo(0f)
            progress.animateTo(strokes.size.toFloat(), tween(durationMillis = strokes.size * 650, easing = LinearEasing))
            if (!loop) break
            delay(1200)
        }
    }
    val ink = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        gridLines(faint)
        val scale = size.width / StrokeMath.BOX
        val width = 4.2f * scale
        strokes.forEachIndexed { i, s ->
            val path = s.toPath(scale)
            drawPath(path, faint, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            val p = (progress.value - i).coerceIn(0f, 1f)
            if (p > 0f) {
                val measure = PathMeasure().apply { setPath(path, false) }
                val partial = Path()
                measure.getSegment(0f, measure.length * p, partial, true)
                drawPath(partial, if (p < 1f) accent else ink, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}


/** How the writing canvas guides the learner. */
enum class WritingGuide { Trace, Guided, Memory }

/**
 * A square to write in. Finished strokes are reported in KanjiVG's 109x109 coordinates; the
 * caller decides whether each was right ([accepted]) and the canvas shows the clean strokes, or,
 * with [drawn] (freehand), the learner's own ink for them, with the model shown faintly once the
 * character is complete.
 */
@Composable
fun WritingCanvas(
    strokes: List<ReferenceStroke>,
    accepted: Int,
    guide: WritingGuide,
    hintIndex: Int?,
    flashWrong: List<Pt>?,
    onStroke: (List<Pt>) -> Unit,
    modifier: Modifier = Modifier,
    revealIndex: Int? = null,
    drawn: List<List<Pt>>? = null,
) {
    val live = remember { mutableStateListOf<Offset>() }
    var canvasSize by remember { mutableStateOf(1f) }
    val ink = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    val wrong = MaterialTheme.colorScheme.error
    Canvas(
        modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(strokes, accepted) {
                detectDragGestures(
                    onDragStart = { live.clear(); live.add(it) },
                    onDrag = { change, _ -> live.add(change.position) },
                    onDragEnd = {
                        val scale = StrokeMath.BOX / canvasSize
                        onStroke(live.map { Pt(it.x * scale, it.y * scale) })
                        live.clear()
                    },
                    onDragCancel = { live.clear() },
                )
            },
    ) {
        canvasSize = size.width
        gridLines(faint)
        val scale = size.width / StrokeMath.BOX
        val width = 4.2f * scale
        val style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (guide == WritingGuide.Trace) strokes.forEach { drawPath(it.toPath(scale), faint, style = style) }
        if (guide == WritingGuide.Guided) strokes.drop(accepted).forEach { drawPath(it.toPath(scale), faint.copy(alpha = 0.35f), style = style) }
        if (drawn == null) {
            strokes.take(accepted).forEach { drawPath(it.toPath(scale), ink, style = style) }
        } else {
            if (accepted >= strokes.size) strokes.forEach { drawPath(it.toPath(scale), accent.copy(alpha = 0.25f), style = style) }
            drawn.filter { it.size > 1 }.forEach { pts ->
                val path = Path().apply {
                    moveTo(pts[0].x * scale, pts[0].y * scale)
                    pts.drop(1).forEach { lineTo(it.x * scale, it.y * scale) }
                }
                drawPath(path, ink, style = style)
            }
        }
        revealIndex?.let { strokes.getOrNull(it) }?.let { drawPath(it.toPath(scale), accent, style = style) }
        hintIndex?.let { strokes.getOrNull(it) }?.segments?.firstOrNull()?.let { seg ->
            drawCircle(accent, 7f * scale / 2, Offset(seg.p0.x * scale, seg.p0.y * scale))
        }
        flashWrong?.takeIf { it.size > 1 }?.let { pts ->
            val path = Path().apply {
                moveTo(pts[0].x * scale, pts[0].y * scale)
                pts.drop(1).forEach { lineTo(it.x * scale, it.y * scale) }
            }
            drawPath(path, wrong, style = style)
        }
        if (live.size > 1) {
            val path = Path().apply {
                moveTo(live[0].x, live[0].y)
                live.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, ink, style = style)
        }
    }
}

/** A plain drawing pad for handwriting recognition: returns raw strokes with timestamps. */
@Composable
fun DrawingPad(
    strokes: List<List<Offset>>,
    onStrokesChange: (List<List<Offset>>) -> Unit,
    modifier: Modifier = Modifier,
    onSize: (Float) -> Unit = {},
) {
    val live = remember { mutableStateListOf<Offset>() }
    val ink = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.outlineVariant
    Canvas(
        modifier.fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .pointerInput(strokes) {
                detectDragGestures(
                    onDragStart = { live.clear(); live.add(it) },
                    onDrag = { change, _ -> live.add(change.position) },
                    onDragEnd = {
                        onStrokesChange(strokes + listOf(live.toList()))
                        live.clear()
                    },
                    onDragCancel = { live.clear() },
                )
            },
    ) {
        onSize(size.width)
        gridLines(faint)
        val style = Stroke(10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        (strokes + listOf(live.toList())).filter { it.size > 1 }.forEach { s ->
            drawPath(Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }, ink, style = style)
        }
    }
}
