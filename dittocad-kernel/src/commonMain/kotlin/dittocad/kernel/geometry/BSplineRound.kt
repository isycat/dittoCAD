package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * This surface, a round a file wrote as a B-spline, rolled on past the side the points [side] lie on to where it comes to
 * [other]: each line of its net across that side goes on round the circle it bends round, the way it leaves the side, so
 * that the round keeps its radius, where its own polynomial or its slope carried on would leave it. It stops halfway
 * between [other] and a half turn, so that it runs past [other] and never back on itself. Unchanged where it was, and
 * its parameters there. Null where it is rational or closes round, bends round no circle across the side, or does not
 * come to [other] within a half turn.
 */
internal fun BSplineSurface.rolledOnTo(side: List<Vec3>, other: Surface, tolerance: Tolerance): BSplineSurface? {
    val closesRound = periodU != null || periodV != null
    if (weights != null || closesRound || minOf(degreeU, degreeV) < 2) return null
    val places = side.map(::parameters)
    val off = { span: ClosedFloatingPointRange<Double>, t: Double, end: Double -> abs(t - end) / (span.endInclusive - span.start) }
    val sides = mapOf(
        Side.START_U to places.maxOf { off(spanU, it.x, spanU.start) },
        Side.END_U to places.maxOf { off(spanU, it.x, spanU.endInclusive) },
        Side.START_V to places.maxOf { off(spanV, it.y, spanV.start) },
        Side.END_V to places.maxOf { off(spanV, it.y, spanV.endInclusive) },
    )
    return when (sides.minBy { it.value }.key) {
        Side.END_U -> rolledPastEndU(side, other, tolerance)
        Side.START_U -> reversedU().rolledPastEndU(side, other, tolerance)?.reversedU()
        Side.END_V -> transposed().rolledPastEndU(side, other, tolerance)?.transposed()
        Side.START_V -> transposed().reversedU().rolledPastEndU(side, other, tolerance)?.reversedU()?.transposed()
    }
}

private fun BSplineSurface.rolledPastEndU(side: List<Vec3>, other: Surface, tolerance: Tolerance): BSplineSurface? {
    val turn = side.maxOf { turnTo(it, other, tolerance) ?: return null }
    val rolled = clamped()
    val by = (turn + PI) / 2
    val lines = rolled.net.first().indices.map { j ->
        BSplineCurve(degreeU, rolled.knotsU, rolled.net.map { it[j] }).arcPast(by) ?: return null
    }
    // As long in its parameter as the arc is beside what is there, so that no line runs faster on one side than the other.
    val leg = rolled.net.let { it.last()[0].distanceTo(it[it.size - 2][0]) } * degreeU
    val span = (rolled.spanU.endInclusive - rolled.knotsU.last { it < rolled.spanU.endInclusive }) *
        lines.first().first.zipWithNext { a, b -> a.distanceTo(b) }.sum() / leg
    val end = rolled.spanU.endInclusive
    val arcs = (1..degreeU).map { i -> lines.map { it.first[i] } to List(lines.size) { lines.first().second[i] } }
    return BSplineSurface(
        degreeU,
        degreeV,
        rolled.knotsU.dropLast(1) + List(degreeU + 1) { end + span },
        rolled.knotsV,
        rolled.net + arcs.map { it.first },
        List(rolled.net.size) { List(lines.size) { 1.0 } } + arcs.map { it.second },
    )
}

/** How far round its circle the section of this surface through [p], on its last side along u, goes on to [other]. */
private fun BSplineSurface.turnTo(p: Vec3, other: Surface, tolerance: Tolerance): Double? {
    val v = parameters(p).y
    val at = { share: Double -> point(Vec2(spanU.start + (spanU.endInclusive - spanU.start) * share, v)) }
    val circle = circleThrough(at(0.0), at(1.0 / 2), at(1.0))
    val from = circle.parameter(at(1.0))
    return curveSurfaceContact(circle, from, from + PI, other, tolerance).takeIf { !it.liesOnSurface }?.parameters
        ?.map { it - from }?.filter { it > 0.0 }?.minOrNull()
}

/**
 * The points and weights of the arc of [turn] radians that carries this curve on past its end: the way it ends, round
 * the circle through its two ends and its middle. Null for a straight curve.
 */
private fun BSplineCurve.arcPast(turn: Double): Pair<List<Vec3>, List<Double>>? {
    val last = point(to)
    val circle = circleThrough(point(from), point((from + to) / 2), last)
    if (!circle.radius.isFinite()) return null
    val way = derivative(to).normalized()
    val inward = (circle.frame.origin - last).let { it - way * (it dot way) }.normalized()
    val middle = cos(turn / 2)
    val corner = last + way * (circle.radius * tan(turn / 2))
    val end = last + way * (circle.radius * sin(turn)) + inward * (circle.radius * (1 - cos(turn)))
    // The three points of an arc, raised a degree at a time to the curve's own, on their weighted places.
    var net = listOf(last to 1.0, corner * middle to middle, end to 1.0)
    while (net.size <= degree) {
        val n = net.size
        net = (0..n).map { i ->
            val share = i.toDouble() / n
            val before = net.getOrNull(i - 1)
            val here = net.getOrNull(i)
            val place = (before?.first ?: Vec3.ZERO) * share + (here?.first ?: Vec3.ZERO) * (1 - share)
            place to (before?.second ?: 0.0) * share + (here?.second ?: 0.0) * (1 - share)
        }
    }
    return net.map { (place, weight) -> place / weight } to net.map { it.second }
}
