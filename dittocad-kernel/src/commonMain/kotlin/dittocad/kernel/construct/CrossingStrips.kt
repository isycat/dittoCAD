package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class CrossingStrips(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)

    fun moved(distance: Double): Body? {
        val plane = face.surface as? Plane ?: return null
        val edges = rectangle() ?: return null
        val delta = face.normalAt(plane.frame.origin) * distance
        return if (delta.length > fit.linear && delta.isFinite) {
            val landing = Plane(plane.frame.copy(origin = plane.frame.origin + delta))
            across(edges, landing, delta) ?: across(edges.drop(1) + edges.first(), landing, delta)
        } else {
            null
        }
    }

    private fun across(edges: List<Coedge>, landing: Plane, delta: Vec3): Body? {
        val a = cap(edges[0].edge) ?: return null
        val b = cap(edges[2].edge) ?: return null
        val from = edges[1]
        val to = edges[3].reversed()
        val axis = from.endVertex.position - from.startVertex.position
        val aligned = axis.length > fit.linear && (axis - (to.endVertex.position - to.startVertex.position)).length <= fit.linear
        return if (aligned && a.across(axis.normalized()) && b.across(axis.normalized())) {
            Cut(a, b, axis, landing, delta.normalized()).made(from, to)
        } else {
            null
        }
    }

    private fun rectangle(): List<Coedge>? {
        val rim = face.loops.singleOrNull()?.coedges?.takeIf { it.size == 4 } ?: return null
        return rim.takeIf { rim.all { it.edge.curve is Line } && rim.map { it.startVertex }.distinct().size == rim.size }
    }

    private fun cap(edge: Edge) = neighbours(edge).singleOrNull { it !== face }?.takeIf { it.surface is Plane }

    private fun Face.across(axis: Vec3) = ((surface as Plane).frame.z cross axis).length <= fit.angular

    private class Span(val wall: Face, val post: Coedge, val first: Coedge, val second: Coedge, val next: Coedge)

    private class Stop(val span: Span, first: Edge, second: Edge, val post: Edge) {
        val replacement = mapOf(span.post.edge to post, span.first.edge to first, span.second.edge to second)
        val a = Coedge(post, span.post.forward).startVertex
        val b = Coedge(post, span.post.forward).endVertex
    }

    private class Walk(val gone: List<Span>, val stop: Stop)

    private inner class Cut(val top: Face, val bottom: Face, val axis: Vec3, val plane: Plane, val direction: Vec3) {
        fun made(from: Coedge, to: Coedge): Body? {
            val left = walk(from) ?: return null
            val right = walk(to) ?: return null
            val gone = left.gone + right.gone
            val removed = gone.map { it.wall }.toSet()
            val stops = listOf(left.stop, right.stop)
            val distinct = removed.size == gone.size && stops[0].span.wall !== stops[1].span.wall
            val vertices = mapOf(
                from.startVertex to left.stop.a,
                from.endVertex to left.stop.b,
                to.startVertex to right.stop.a,
                to.endVertex to right.stop.b,
            )
            val width = (from.startVertex.position - to.startVertex.position).normalized()
            val length = (left.stop.a.position - right.stop.a.position) dot width
            val separate = distinct && !rimChamfer(left) && !rimChamfer(right) && stops.none { it.span.wall in removed }
            return if (separate && gone.isNotEmpty() && length > fit.linear) {
                joined(gone, stops, vertices)
            } else {
                null
            }
        }

        private fun rimChamfer(walk: Walk): Boolean {
            val span = walk.gone.firstOrNull() ?: return false
            val next = walk.gone.getOrNull(1)?.wall ?: walk.stop.span.wall
            if (span.wall.surface !is Plane || next.surface !is Plane) return false
            val nFace = face.normalAt(span.post.edge.midpoint)
            val nWall = span.wall.normalAt(span.post.edge.midpoint)
            val nNext = next.normalAt(span.next.edge.midpoint)
            val a = nFace dot nWall
            val b = nNext dot nWall
            return a > fit.angular && b > fit.angular && abs(a - b) <= fit.angular
        }

        private fun walk(first: Coedge): Walk? {
            val visited = mutableSetOf(face)
            val gone = mutableListOf<Span>()
            var last = face
            var post = first
            while (true) {
                val wall = neighbours(post.edge).singleOrNull { it !== last }?.takeIf(visited::add) ?: return null
                val span = span(wall, post) ?: return null
                val p = height(span.next.startVertex.position)
                val q = height(span.next.endVertex.position)
                if (maxOf(p, q) >= -fit.linear) return finish(gone, span, minOf(p, q))
                gone += span
                last = wall
                post = span.next
            }
        }

        private fun finish(gone: List<Span>, span: Span, nearest: Double): Walk? =
            if (nearest > fit.linear) stop(span)?.let { Walk(gone, it) } else null

        private fun span(wall: Face, post: Coedge): Span? {
            val sides = wall.loops.singleOrNull()?.coedges?.takeIf { it.size == 4 } ?: return null
            val pivot = sides.indexOfFirst { it.edge === post.edge }
            val run = if (sides[pivot].forward == post.forward) {
                sides.drop(pivot) + sides.take(pivot)
            } else {
                (sides.drop(pivot + 1) + sides.take(pivot + 1)).asReversed().map { it.reversed() }
            }
            val next = run[2].reversed()
            val first = run[3].reversed()
            val second = run[1]
            val parallel = (next.endVertex.position - next.startVertex.position - axis).length <= fit.linear
            val across = next.edge.curve is Line && parallel && straight(wall)
            return Span(wall, post, first, second, next).takeIf { across && reaches(first, top) && reaches(second, bottom) }
        }

        private fun straight(wall: Face): Boolean = when (val surface = wall.surface) {
            is Plane -> abs(axis.normalized() dot surface.frame.z) <= fit.angular
            is BSplineSurface -> extruded(surface) || extruded(surface.transposed())
            else -> false
        }

        private fun extruded(surface: BSplineSurface): Boolean {
            if (surface.degreeV != 1 || surface.weights != null || surface.net.first().size != 2) return false
            val along = surface.net.first().last() - surface.net.first().first()
            return along.length > fit.linear && (axis.normalized() cross along.normalized()).length <= fit.angular &&
                surface.net.all { (it.last() - it.first() - along).length <= fit.linear }
        }

        private fun height(p: Vec3) = (p - plane.frame.origin) dot direction

        private fun reaches(use: Coedge, cap: Face): Boolean {
            val edge = use.edge
            val curve = edge.curve
            val start = height(curve.point(use.startParameter))
            val end = height(curve.point(use.endParameter))
            if (start >= -fit.linear || end - start <= fit.linear) return false
            val passes = when (curve) {
                is BSplineCurve -> curve.clearOrCrossesOnce(use.startParameter, use.endParameter, fit, ::height)
                is Line -> true
                else -> false
            }
            return passes && cap in neighbours(edge)
        }

        private fun stop(span: Span): Stop? {
            val first = trimmed(span.first) ?: return null
            val second = trimmed(span.second) ?: return null
            val a = Coedge(first, span.first.forward).startVertex
            val b = Coedge(second, span.second.forward).startVertex
            return if ((b.position - a.position - axis).length <= fit.linear) {
                val post = if (span.post.forward) join(a, b) else join(b, a)
                Stop(span, first, second, post)
            } else {
                null
            }
        }

        private fun trimmed(use: Coedge): Edge? {
            val edge = use.edge
            val curve = edge.curve
            if (height(curve.point(use.startParameter)) >= -fit.linear || height(curve.point(use.endParameter)) <= fit.linear) return null
            val t = zero(edge, use.startParameter, use.endParameter)
            val v = Vertex(curve.point(t))
            if (abs(height(v.position)) > fit.linear) return null
            return if (use.forward) {
                Edge(curve, t, edge.end, v, edge.endVertex)
            } else {
                Edge(curve, edge.start, t, edge.startVertex, v)
            }
        }

        // A sign change and at most one crossing make a single bracket sufficient.
        private tailrec fun zero(edge: Edge, lo: Double, hi: Double): Double {
            val mid = (lo + hi) / 2.0
            return when {
                mid == lo || mid == hi -> mid
                height(edge.curve.point(mid)) > 0.0 -> zero(edge, lo, mid)
                else -> zero(edge, mid, hi)
            }
        }

        private fun join(a: Vertex, b: Vertex): Edge {
            val d = b.position - a.position
            return Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
        }

        private fun joined(gone: List<Span>, stops: List<Stop>, vertices: Map<Vertex, Vertex>): Body? {
            val replacements = stops[0].replacement + stops[1].replacement
            val moved = face.edges.associateWith { edge ->
                val a = vertices.getValue(edge.startVertex)
                val b = vertices.getValue(edge.endVertex)
                val post = stops.singleOrNull { (it.a === a && it.b === b) || (it.a === b && it.b === a) }?.post
                if (post == null) Coedge(join(a, b), true) else Coedge(post, post.startVertex === a)
            }
            val removed = gone.flatMapTo(mutableSetOf()) { listOf(it.first.edge, it.second.edge) }
            val run = moved + replacements.mapValues { Coedge(it.value, true) }
            fun update(source: Face) = source.loops.map { loop ->
                val uses = loop.coedges.filterNot { it.edge in removed }.map { use ->
                    run[use.edge]?.let { if (use.forward) it else it.reversed() } ?: use
                }
                Loop(uses)
            }
            val cap = Face(plane, face.forward, update(face), face.name, face.origins)
            val walls = listOf(top, bottom) + stops.map { it.span.wall }
            val kept = walls.associateWith { listOf(it.withLoops(update(it))) }
            val changes = gone.associate { it.wall to emptyList<Face>() } + kept + (face to listOf(cap))
            val made = carriedBody(body, changes, emptyList())
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }
    }
}

// Positive weights preserve signs, and a spline crosses a plane at most as often as its control polygon.
internal fun BSplineCurve.clearOrCrossesOnce(start: Double, end: Double, fit: Tolerance, height: (Vec3) -> Double): Boolean {
    val low = minOf(start, end)
    val high = maxOf(start, end)
    if (low < from || high > to || low == high) return false
    val controls = between(low, high).points
    val heights = (if (start < end) controls else controls.asReversed()).map(height)
    val split = heights.indexOfFirst { it >= -fit.linear }
    return split < 0 || (split > 0 && heights.drop(split).all { it > fit.linear })
}
