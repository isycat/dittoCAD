package dittocad.kernel.construct

import dittocad.kernel.geometry.BEZIER_CUBIC
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TraceNumbers
import dittocad.kernel.geometry.controlPoint
import dittocad.kernel.geometry.crossPatch
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.refined
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sqrt

internal class OffsetSeams(val surfaces: Map<Face, Surface>, val rails: Map<Edge, BSplineCurve> = emptyMap())

internal fun offsetSeams(uses: List<Pair<Face, Edge>>, inner: Map<Face, Surface>, distance: Double, fit: Tolerance): OffsetSeams {
    val pairs = uses.groupBy({ it.second }, { it.first }).filterValues { it.size == 2 }
    val ends = pairs.keys.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount()
    val surfaces = inner.toMutableMap()
    val rails = mutableMapOf<Edge, BSplineCurve>()
    // Project the straight sides before introducing knots for the curved sides opposite them.
    val (planes, rest) = pairs.entries.partition { (_, walls) -> walls.any { inner[it] is Plane } }
    for ((edge, walls) in planes + rest) {
        if (edge.curve !is Line || ends[edge.startVertex] != 1 || ends[edge.endVertex] != 1) continue
        val changes = if (walls.all { surfaces[it] is BSplineSurface }) {
            paired(edge, walls, surfaces, distance, fit)
        } else {
            listOfNotNull(join(edge, walls, surfaces, distance, fit))
        }
        changes.forEach { change ->
            surfaces[change.wall] = change.surface
            rails[edge] = change.rail
        }
    }
    return OffsetSeams(surfaces, rails)
}

private class Join(val wall: Face, val surface: BSplineSurface, val rail: BSplineCurve)

private fun paired(edge: Edge, walls: List<Face>, surfaces: Map<Face, Surface>, distance: Double, fit: Tolerance): List<Join> {
    val precision = minOf(fit.linear, Tolerance.DEFAULT.linear)
    val sides = walls.mapNotNull { boundary(it, edge, precision) }
    val fitted = walls.mapNotNull { (surfaces[it] as? BSplineSurface)?.takeIf { s -> s.clampedCubic() } }
    if (sides.size != walls.size || fitted.size != walls.size) return emptyList()
    val rows = sides.mapIndexed { i, side -> side.alongEdge(fitted[i]) }
    // Opposite parameter directions agree in edge order. The mean halves the largest correction at every parameter.
    val points = rows.first().zip(rows.last()) { a, b -> (a + b) / 2.0 }
    val shift = polynomial(points.zip(rows.first(), Vec3::minus))
    if (shift.dot(shift).c.max() > fit.linear * fit.linear) return emptyList()
    val knots = List(BEZIER_CUBIC + 1) { edge.start } + List(BEZIER_CUBIC + 1) { edge.end }
    val rail = BSplineCurve(BEZIER_CUBIC, knots, points)
    val joins = walls.mapIndexedNotNull { i, wall ->
        val changed = sides[i].join(fitted[i], rail)
        val signed = if (wall.forward) distance else -distance
        changed?.takeIf { it.follows(wall.surface as BSplineSurface, signed, fit) }?.let { Join(wall, it, rail) }
    }
    return if (joins.size == walls.size) joins else emptyList()
}

private fun join(edge: Edge, walls: List<Face>, surfaces: Map<Face, Surface>, distance: Double, fit: Tolerance): Join? {
    val wall = walls.singleOrNull { surfaces[it] is BSplineSurface } ?: return null
    val neighbour = walls.singleOrNull { it !== wall } ?: return null
    val fitted = surfaces.getValue(wall) as BSplineSurface
    val precision = minOf(fit.linear, Tolerance.DEFAULT.linear)
    val side = boundary(wall, edge, precision)?.takeIf { fitted.clampedCubic() } ?: return null
    val rail = when (val other = surfaces.getValue(neighbour)) {
        is Plane -> projected(edge, other)
        is OffsetSurface -> boundary(neighbour, edge, precision)?.offset(edge, other, precision)
        else -> null
    }
    val signed = if (wall.forward) distance else -distance
    return rail?.let { curve ->
        val changed = side.join(fitted, curve, fit)
        if (changed != null && changed.follows(wall.surface as BSplineSurface, signed, fit)) Join(wall, changed, curve) else null
    }
}

private fun boundary(wall: Face, edge: Edge, precision: Double): Boundary? {
    val spline = wall.surface as? BSplineSurface ?: return null
    if (!spline.clampedCubic() || edge.end <= edge.start) return null
    val a = edge.startVertex.position
    val b = edge.endVertex.position
    return listOf(true, false).mapNotNull { first ->
        val points = spline.net.map { if (first) it.first() else it.last() }
        val reverse = points.first().distanceTo(a) > points.first().distanceTo(b)
        Boundary(first, reverse).takeIf {
            points.indices.all { i ->
                val t = (if (reverse) points.lastIndex - i else i).toDouble() / BEZIER_CUBIC
                points[i].distanceTo(a + (b - a) * t) <= precision
            }
        }
    }.singleOrNull()
}

private fun BSplineSurface.clampedCubic() = weights == null && degreeU == BEZIER_CUBIC &&
    net.size == BEZIER_CUBIC + 1 && degreeV == BEZIER_CUBIC && knotsU.clampedEnds() && knotsV.clampedEnds()

private fun List<Double>.clampedEnds() = this[BEZIER_CUBIC] == first() && this[lastIndex - BEZIER_CUBIC] == last()

private fun projected(edge: Edge, plane: Plane): BSplineCurve {
    fun onPlane(t: Double) = plane.point(plane.parameters(edge.curve.point(t)))
    val a = onPlane(edge.start)
    val b = onPlane(edge.end)
    val knots = List(BEZIER_CUBIC + 1) { edge.start } + List(BEZIER_CUBIC + 1) { edge.end }
    return BSplineCurve(BEZIER_CUBIC, knots, List(BEZIER_CUBIC + 1) { a + (b - a) * (it.toDouble() / BEZIER_CUBIC) })
}

private class Boundary(private val first: Boolean, private val reverse: Boolean) {
    private fun along(knots: List<Double>, lo: Double, hi: Double): List<Double> {
        val ordered = if (reverse) knots.asReversed() else knots
        return ordered.map { t ->
            val x = (t - knots.first()) / (knots.last() - knots.first())
            when (t) {
                knots.first() -> if (reverse) hi else lo
                knots.last() -> if (reverse) lo else hi
                else -> if (reverse) hi - (hi - lo) * x else lo + (hi - lo) * x
            }
        }
    }

    fun offset(edge: Edge, surface: OffsetSurface, precision: Double): BSplineCurve? {
        val base = surface.base
        if (!base.clampedCubic() || surface.distance == 0.0) return null
        val u0 = if (reverse) base.knotsU.last() else base.knotsU.first()
        val u1 = if (reverse) base.knotsU.first() else base.knotsU.last()
        val v = if (first) base.knotsV.first() else base.knotsV.last()
        val rate = (u1 - u0) / (edge.end - edge.start)
        fun uv(t: Double) = Vec2(u0 + (t - edge.start) * rate, v)
        // A point error e gives at most 2re + e² in squared length and e laterally.
        val rail = hermiteThrough(
            { surface.point(uv(it)) },
            { surface.derivatives(uv(it)).first * rate },
            edge.start,
            edge.end,
            precision / 3.0,
        )
        val spans = refine(base, rail) ?: return null
        val points = if (reverse) rail.points.asReversed() else rail.points
        return rail.takeIf {
            (0 until points.lastIndex step BEZIER_CUBIC).all { start ->
                val range = start..start + BEZIER_CUBIC
                val rows = spans.net.slice(range)
                val ends = rows.map { if (first) it.first() else it.last() }
                val steps = rows.map { if (first) it[1] - it.first() else it.last() - it[it.lastIndex - 1] }
                val delta = ends.mapIndexed { i, p -> points[start + i] - p }
                val normal = polynomial(ends).derivative(true, 1.0).crossPatch(polynomial(steps))
                follows(normal, polynomial(delta), surface.distance, precision)
            }
        }
    }

    private fun refine(s: BSplineSurface, rail: BSplineCurve): BSplineSurface? {
        val knots = along(rail.knots, s.knotsU.first(), s.knotsU.last())
        val breaks = knots.drop(BEZIER_CUBIC + 1).dropLast(BEZIER_CUBIC + 1)
        return s.refined(breaks, emptyList()).takeIf { it.knotsU == knots }
    }

    fun alongEdge(s: BSplineSurface): List<Vec3> {
        val points = s.net.map { if (first) it.first() else it.last() }
        return if (reverse) points.asReversed() else points
    }

    fun join(s: BSplineSurface, rail: BSplineCurve, fit: Tolerance? = null): BSplineSurface? {
        val refined = refine(s, rail) ?: return null
        val points = if (reverse) rail.points.asReversed() else rail.points
        val net = refined.net.mapIndexed { i, row ->
            val delta = points[i] - if (first) row.first() else row.last()
            if (fit != null && delta.length > fit.linear) return null
            // Equal shifts of the outer two columns preserve the derivative across the boundary.
            row.mapIndexed { j, p -> if ((if (first) j else row.lastIndex - j) < 2) p + delta else p }
        }
        return refined.copy(net = net)
    }
}

private fun polynomial(points: List<Vec3>) =
    BernsteinPatch(points.lastIndex, 0, TraceNumbers.AXES, points.flatMap { listOf(it.x, it.y, it.z) }.toDoubleArray())

private fun follows(normal: BernsteinPatch, shift: BernsteinPatch, distance: Double, precision: Double): Boolean {
    val least = normal.dot(normal).c.min()
    if (distance == 0.0 || least <= 0.0 || shift.dot(normal).c.any { it * distance <= 0.0 }) return false
    val r = abs(distance)
    val lateral = shift.crossPatch(normal).most() / sqrt(least)
    // The squared axial component is the squared length less the squared lateral component.
    val axial = (shift.dot(shift).c.maxOf { abs(it - r * r) } + lateral * lateral) / r
    return axial * axial + lateral * lateral <= precision * precision
}

private fun SpanPatch.positions(): BernsteinPatch {
    val points = (0..degreeU).flatMap { i -> (0..degreeV).map { j -> controlPoint(i, j) } }
    return BernsteinPatch(degreeU, degreeV, TraceNumbers.AXES, points.flatMap { listOf(it.x, it.y, it.z) }.toDoubleArray())
}

private fun BernsteinPatch.normal() = derivative(true, 1.0).crossPatch(derivative(false, 1.0))

private fun BSplineSurface.follows(base: BSplineSurface, distance: Double, fit: Tolerance): Boolean {
    val refined = base.refined(knotsU.distinct().drop(1).dropLast(1), knotsV.distinct().filter { it !in base.knotsV })
    val before = refined.spanPatches()
    val after = spanPatches()
    return before.size == after.size && before.indices.all { i ->
        val a = before[i].positions()
        val b = after[i].positions()
        val normal = a.normal()
        val shift = BernsteinPatch(a.p, a.q, a.parts, DoubleArray(a.c.size) { j -> b.c[j] - a.c[j] })
        before[i].span == after[i].span && normal.dot(b.normal()).c.all { it > 0.0 } && follows(normal, shift, distance, fit.linear)
    }
}
