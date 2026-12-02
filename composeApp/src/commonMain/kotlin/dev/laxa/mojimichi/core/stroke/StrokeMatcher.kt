package dev.laxa.mojimichi.core.stroke

import kotlin.math.hypot
import kotlin.math.sqrt

/** A point in KanjiVG's 109x109 coordinate box. */
data class Pt(val x: Float, val y: Float)

/** A cubic Bézier segment. */
data class Cubic(val p0: Pt, val c1: Pt, val c2: Pt, val p3: Pt) {
    fun at(t: Float): Pt {
        val u = 1 - t
        val a = u * u * u
        val b = 3 * u * u * t
        val c = 3 * u * t * t
        val d = t * t * t
        return Pt(a * p0.x + b * c1.x + c * c2.x + d * p3.x, a * p0.y + b * c1.y + c * c2.y + d * p3.y)
    }
}

/** One reference stroke: its drawing path and evenly spaced sample points for matching. */
class ReferenceStroke(val index: Int, val type: String, val segments: List<Cubic>) {
    val points: List<Pt> by lazy { StrokeMath.resample(segments.flatMap { seg -> (0..16).map { seg.at(it / 16f) } }) }

    companion object {
        /** Parses the dictionary's compact format: "x y,x1 y1 x2 y2 x y,...". */
        fun parse(index: Int, type: String, path: String): ReferenceStroke {
            val groups = path.split(',').map { g -> g.trim().split(' ').map(String::toFloat) }
            var cur = Pt(groups[0][0], groups[0][1])
            val segs = groups.drop(1).map { v ->
                Cubic(cur, Pt(v[0], v[1]), Pt(v[2], v[3]), Pt(v[4], v[5])).also { cur = it.p3 }
            }
            return ReferenceStroke(index, type, segs)
        }
    }
}

object StrokeMath {
    const val BOX = 109f
    const val SAMPLES = 32

    /** [n] points evenly spaced along the polyline [raw]. */
    fun resample(raw: List<Pt>, n: Int = SAMPLES): List<Pt> {
        if (raw.isEmpty()) return emptyList()
        if (raw.size == 1) return List(n) { raw[0] }
        val cumulative = FloatArray(raw.size)
        for (i in 1 until raw.size) cumulative[i] = cumulative[i - 1] + dist(raw[i - 1], raw[i])
        val total = cumulative.last()
        if (total == 0f) return List(n) { raw[0] }
        val out = ArrayList<Pt>(n)
        var j = 0
        for (k in 0 until n) {
            val target = total * k / (n - 1)
            while (j < raw.size - 2 && cumulative[j + 1] < target) j++
            val seg = cumulative[j + 1] - cumulative[j]
            val t = if (seg == 0f) 0f else ((target - cumulative[j]) / seg).coerceIn(0f, 1f)
            out += Pt(raw[j].x + (raw[j + 1].x - raw[j].x) * t, raw[j].y + (raw[j + 1].y - raw[j].y) * t)
        }
        return out
    }

    fun dist(a: Pt, b: Pt): Float = hypot(a.x - b.x, a.y - b.y)

    fun length(points: List<Pt>): Float = points.zipWithNext().sumOf { (a, b) -> dist(a, b).toDouble() }.toFloat()
}

enum class Strictness(val shapeTolerance: Float, val endpointTolerance: Float) {
    /** Thresholds are fractions of the 109-unit box. */
    Lenient(0.16f, 0.22f),
    Normal(0.12f, 0.17f),
    Strict(0.09f, 0.13f),
}

sealed interface StrokeResult {
    data object Correct : StrokeResult
    /** Right place and shape, drawn the wrong way round. */
    data object WrongDirection : StrokeResult
    /** The stroke matches a later stroke: drawn out of order. */
    data class WrongOrder(val matchedIndex: Int) : StrokeResult
    data object WrongShape : StrokeResult
    /** Too short to judge (an accidental tap). */
    data object TooShort : StrokeResult
}

/**
 * Checks hand-drawn strokes one at a time against KanjiVG reference strokes.
 * Drawn points must already be mapped into the 109x109 box.
 */
class StrokeMatcher(private val strictness: Strictness = Strictness.Normal) {

    fun check(drawn: List<Pt>, expected: ReferenceStroke, remaining: List<ReferenceStroke>): StrokeResult {
        if (drawn.size < 2) return StrokeResult.TooShort
        val ref = expected.points
        val refLength = StrokeMath.length(ref)
        val drawnLength = StrokeMath.length(drawn)
        // A dot (丶) is short; anything shorter than 25% of the reference or 4 units is a tap.
        if (drawnLength < maxOf(4f, refLength * 0.25f) && refLength > 8f) return StrokeResult.TooShort
        val pts = StrokeMath.resample(drawn)

        if (matches(pts, ref)) return StrokeResult.Correct
        if (matches(pts.asReversed(), ref)) return StrokeResult.WrongDirection
        remaining.firstOrNull { it.index != expected.index && matches(pts, it.points) }?.let {
            return StrokeResult.WrongOrder(it.index)
        }
        return StrokeResult.WrongShape
    }

    private fun matches(drawn: List<Pt>, ref: List<Pt>): Boolean {
        val box = StrokeMath.BOX
        val endpointLimit = strictness.endpointTolerance * box
        if (StrokeMath.dist(drawn.first(), ref.first()) > endpointLimit) return false
        if (StrokeMath.dist(drawn.last(), ref.last()) > endpointLimit) return false
        val mean = drawn.indices.sumOf { StrokeMath.dist(drawn[it], ref[it]).toDouble() } / drawn.size
        if (mean > strictness.shapeTolerance * box) return false
        return direction(drawn, ref) > 0.5f
    }

    /** Cosine similarity of the start-to-end vectors. */
    private fun direction(a: List<Pt>, b: List<Pt>): Float {
        val ax = a.last().x - a.first().x
        val ay = a.last().y - a.first().y
        val bx = b.last().x - b.first().x
        val by = b.last().y - b.first().y
        val la = sqrt(ax * ax + ay * ay)
        val lb = sqrt(bx * bx + by * by)
        // Very short strokes (dots) have no reliable direction.
        if (la < 3f || lb < 3f) return 1f
        return (ax * bx + ay * by) / (la * lb)
    }
}
