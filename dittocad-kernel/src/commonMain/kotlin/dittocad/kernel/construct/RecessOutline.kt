package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.flatCrossings
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Loop
import kotlin.math.atan2

internal class RecessOutline(private val frame: Frame, private val wall: Double, private val fit: Tolerance) {
    private val axis = frame.z
    private val offset = OffsetRail(fit)

    fun joined(rims: List<Loop>): Profile? {
        val rails = rims.flatMap { rails(it) ?: return null }
        val paths = RecessCrossings(axis, fit).paths(rails).map(::profile)
        val outer = paths.singleOrNull { !it.isCounterclockwise } ?: return null
        return Profile(outer, paths.filter { it !== outer })
    }

    private fun flat(p: Vec3) = frame.toLocal(p).let { Vec2(it.x, it.y) }

    private fun line(a: Vec3, b: Vec3) = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(a, b))

    private fun shifted(use: Coedge): BSplineCurve? {
        val edge = use.edge
        if (edge.curve is Line) {
            val a = use.startVertex.position
            val b = use.endVertex.position
            val move = (axis cross (b - a).normalized()) * wall
            return line(a + move, b + move)
        }
        val spline = edge.curve as? BSplineCurve ?: return null
        val base = spline.between(edge.start, edge.end)
        return offset.of(if (use.forward) base else base.reversed(), axis, wall)
    }

    // Only an outside corner needs extending. Inside corners close at crossings of the offset sides.
    private fun corner(before: BSplineCurve, after: BSplineCurve, vertex: Vec3): Vec3? {
        val a = before.points.last() - vertex
        val b = after.points.first() - vertex
        if (((a cross b) dot axis) >= 0.0) return null
        val scale = 1.0 + (a dot b) / (wall * wall)
        return if (scale > fit.angular) vertex + (a + b) * (1.0 / scale) else null
    }

    private fun rails(loop: Loop): List<BSplineCurve>? {
        val parts = loop.coedges.map { shifted(it) ?: return null }
        val joins = parts.indices.map { i ->
            corner(parts[(i + parts.lastIndex) % parts.size], parts[i], loop.coedges[i].startVertex.position)
        }
        return parts.flatMapIndexed { i, part ->
            val start = joins[i] ?: part.points.first()
            val end = joins[(i + 1) % parts.size] ?: part.points.last()
            continued(part, start, end)
        }
    }

    private fun continued(part: BSplineCurve, start: Vec3, end: Vec3): List<BSplineCurve> {
        if (part.degree == 1) return listOf(line(start, end))
        val first = part.points.first()
        val last = part.points.last()
        return listOfNotNull(
            if (start.distanceTo(first) > fit.linear) line(start, first) else null,
            part,
            if (end.distanceTo(last) > fit.linear) line(last, end) else null,
        )
    }

    private fun profile(path: List<RecessArc>): ProfileLoop.Path {
        val segments = path.map { arc ->
            val end = flat(arc.end)
            if (arc.curve.degree == 1) {
                Segment.LineTo(end)
            } else {
                val span = arc.curve.between(arc.a, arc.b)
                val points = span.points.map { frame.toLocal(it).copy(z = 0.0) }
                Segment.CurveTo(end, BSplineCurve(span.degree, span.knots, points))
            }
        }
        return ProfileLoop.Path(segments.last().end, segments)
    }
}

private class RecessArc(val curve: BSplineCurve, val a: Double, val b: Double) {
    val start = curve.point(a)
    val end = curve.point(b)
}

private class RecessCrossings(private val axis: Vec3, private val fit: Tolerance) {
    fun paths(rails: List<BSplineCurve>): List<List<RecessArc>> {
        val arcs = split(rails)
        val tree = BoxTree(arcs.map { Aabb(it.start, it.start) })
        val next = arcs.associateWith { arc ->
            val candidates = tree.overlapping(Aabb(arc.end, arc.end), fit.linear).map(arcs::get)
            following(arc, candidates)
        }
        val seen = mutableSetOf<RecessArc>()
        return arcs.mapNotNull { start ->
            val path = mutableListOf<RecessArc>()
            var current = start
            while (seen.add(current)) {
                path += current
                current = next[current] ?: return@mapNotNull null
            }
            val i = path.indexOf(current)
            if (i < 0) null else path.drop(i)
        }
    }

    // Each rim has material on its left. The leftmost continuation keeps the exposed boundary.
    private fun following(arc: RecessArc, candidates: List<RecessArc>): RecessArc? {
        val tangent = arc.curve.derivative(arc.b).normalized()
        return candidates.filter { it.start.distanceTo(arc.end) <= fit.linear }.maxByOrNull { other ->
            val way = other.curve.derivative(other.a).normalized()
            atan2((tangent cross way) dot axis, tangent dot way)
        }
    }

    private fun split(rails: List<BSplineCurve>): List<RecessArc> {
        val bounds = rails.map { Aabb.of(it.points) }
        val tree = BoxTree(bounds)
        val cuts = rails.map { mutableListOf(it.from, it.to) }
        rails.forEachIndexed { i, a ->
            tree.overlapping(bounds[i], fit.linear).filter { it > i }.forEach { j ->
                val b = rails[j]
                flatCrossings(a, b, axis, fit).forEach { (s, p) ->
                    cuts[i] += s
                    cuts[j] += b.parameter(p)
                }
            }
        }
        return rails.flatMapIndexed { i, curve ->
            cuts[i].sorted().zipWithNext { a, b -> RecessArc(curve, a, b) }.filter { it.start.distanceTo(it.end) > fit.linear }
        }
    }
}
