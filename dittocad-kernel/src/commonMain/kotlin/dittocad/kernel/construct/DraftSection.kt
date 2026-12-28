package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Homogeneous
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.WorkCounted
import dittocad.kernel.geometry.bezierPatches
import dittocad.kernel.geometry.binomials
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** The section of a ruled spline beyond its border, where its straight generators meet the neutral plane. */
internal fun BSplineSurface.draftSection(neutral: Frame, tolerance: Tolerance): Curve? {
    val alongV = degreeV == 1 && net.first().size == 2
    val alongU = degreeU == 1 && net.size == 2
    val cut = DraftSection(neutral, tolerance)
    if ((!alongV && !alongU) || !cut.beyond(this)) return null
    val pieces = bezierPatches ?: return null
    val across = if (alongV) cut.cut(pieces.map { it.single() }, knotsU, spanU) else null
    return across ?: if (alongU) cut.cut(pieces.single().map(::turned), knotsV, spanV) else null
}

private fun turned(part: List<List<Homogeneous>>): List<List<Homogeneous>> = part.first().indices.map { j -> part.map { it[j] } }

internal val draftSpans = WorkCounted()

private class DraftSection(private val plane: Frame, tolerance: Tolerance) {
    private val within = tolerance.linear
    private val angular = tolerance.angular

    private fun height(p: Vec3) = (p - plane.origin) dot plane.z

    private data class Pole(val point: Vec3, val weight: Double)

    fun beyond(wall: BSplineSurface): Boolean {
        val side = if (height(wall.net.first().first()) > 0) 1.0 else -1.0
        return wall.net.all { row -> row.all { side * height(it) > within } }
    }

    fun cut(spans: List<List<List<Homogeneous>>>, knots: List<Double>, span: ClosedFloatingPointRange<Double>): Curve? {
        val pieces = spans.map { section(it) ?: return null }
        if (pieces.zipWithNext().any { (a, b) -> a.last().point.distanceTo(b.first().point) > within }) return null
        if (pieces.isEmpty() || pieces.zipWithNext().any { (a, b) -> !smooth(a, b) }) return null
        val poles = pieces.first() + pieces.drop(1).flatMap { it.drop(1) }
        val sign = if (poles.first().weight > 0) 1.0 else -1.0
        if (!poles.all { it.weight * sign > 0 && it.weight.isFinite() && it.point.isFinite }) return null
        val degree = pieces.first().lastIndex
        val ends = knots.filter { it in span }.distinct()
        if (ends.size != pieces.size + 1) return null
        val breaks = listOf(ends.first()) + ends.flatMap { end -> List(degree) { end } } + ends.last()
        val curve = BSplineCurve(degree, breaks, poles.map { it.point }, poles.map { sign * it.weight })
        return straight(poles) ?: circle(curve, pieces) ?: curve
    }

    private fun smooth(a: List<Pole>, b: List<Pole>): Boolean {
        val before = a.last().point - a[a.lastIndex - 1].point
        val after = b[1].point - b.first().point
        return (before dot after) > 0.0 && (before cross after).length <= angular * before.length * after.length
    }

    // The line from A to B crosses at (h(B) A - h(A) B) / (h(B) - h(A)). Multiply in the Bernstein basis.
    private fun section(patch: List<List<Homogeneous>>): List<Pole>? {
        draftSpans.add()
        val degree = patch.lastIndex
        val factors = binomials(degree)
        val product = binomials(degree * 2)
        return product.indices.map { k ->
            val pairs = (maxOf(0, k - degree)..minOf(k, degree)).map { i ->
                val j = k - i
                val a = patch[i].first()
                val b = patch[j].last()
                val weight = factors[i] * factors[j] * a.w * b.w / product[k]
                val low = a.point - plane.origin
                val high = b.point - plane.origin
                val start = low dot plane.z
                val end = high dot plane.z
                Triple((low * end - high * start) * weight, (end - start) * weight, weight)
            }
            val divisor = pairs.sumOf { it.second }
            if (abs(divisor) <= within * pairs.sumOf { it.third }) return null
            val offset = pairs.fold(Vec3.ZERO) { sum, pair -> sum + pair.first } / divisor
            Pole(plane.origin + offset - plane.z * (offset dot plane.z), divisor)
        }
    }

    private fun straight(poles: List<Pole>): Line? {
        val start = poles.first().point
        val direction = (poles.last().point - start).takeIf { it.length > within }?.normalized() ?: return null
        return Line(start, direction).takeIf { poles.all { ((it.point - start) cross direction).length <= within } }
    }

    private fun circle(curve: BSplineCurve, pieces: List<List<Pole>>): Circle? {
        val a = curve.point(curve.from)
        val middle = (curve.from + curve.to) / 2
        val b = curve.point(middle)
        val c = curve.point(curve.to).takeIf { it.distanceTo(a) > within } ?: curve.point((curve.from + middle) / 2)
        if (((b - a) cross (c - a)).length <= within * maxOf(a.distanceTo(b), a.distanceTo(c))) return null
        val round = circleThrough(a, b, c)
        val frame = Frame.fromZ(round.frame.origin, plane.z, b - round.frame.origin)
        return Circle(frame, round.radius).takeIf { ring -> pieces.all { onCircle(it, ring) } }
    }

    // Bound every coefficient of |P - centre|² - r² by r times the resolution and the corresponding squared weight.
    private fun onCircle(piece: List<Pole>, ring: Circle): Boolean {
        val degree = piece.lastIndex
        val factors = binomials(degree)
        val offsets = piece.map { it.point - ring.frame.origin }
        return (0..degree * 2).all { k ->
            val terms = (maxOf(0, k - degree)..minOf(k, degree)).map { i ->
                val j = k - i
                val scale = factors[i] * factors[j] * piece[i].weight * piece[j].weight
                scale * ((offsets[i] dot offsets[j]) - ring.radius * ring.radius) to scale
            }
            abs(terms.sumOf { it.first }) <= ring.radius * within * terms.sumOf { it.second }
        }
    }
}
