package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class OpeningSections(
    private val before: Body,
    private val body: Body,
    private val fit: Tolerance,
    private val asked: Tolerance,
    private val incident: (Vertex) -> List<Edge> = body::edgesEnding,
) {
    fun trimmed(open: Set<FaceName>): Body {
        val patches = open.flatMap(body::facesAnswering).distinct().flatMap { face ->
            val plane = face.surface as? Plane ?: return@flatMap emptyList()
            face.edges.mapNotNull { edge -> patch(face, plane, edge) }
        }
        val count = patches.flatMap { it.keys }.groupingBy { it }.eachCount()
        val separate = patches.filter { it.keys.all { edge -> count[edge] == 1 } }
        if (separate.isEmpty()) return body
        val changes = separate.flatMap { it.entries }.associate { it.toPair() }
        val sides = changes.keys.flatMap(body::facesOn).distinct()
        val replaced = sides.associateWith { listOf(it.withLoops(loops(it, changes))) }
        val made = carriedBody(body, replaced, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), asked) } ?: body
    }

    private fun loops(face: Face, changes: Map<Edge, Coedge>): List<Loop> = face.loops.map { loop ->
        val uses = loop.coedges.map { use ->
            changes[use.edge]?.let { if (use.forward) it else it.reversed() } ?: use
        }
        Loop(uses)
    }

    private fun patch(face: Face, plane: Plane, edge: Edge): Map<Edge, Coedge>? {
        if (edge.curve !is Line || before.holds(edge)) return null
        val a = abs(plane.signedDistance(edge.startVertex.position))
        val b = abs(plane.signedDistance(edge.endVertex.position))
        if (minOf(a, b) > asked.linear || maxOf(a, b) <= asked.linear || maxOf(a, b) > fit.linear) return null
        val wall = body.facesOn(edge).singleOrNull { it !== face && it.surface is BSplineSurface }
        return wall?.let { Trim(plane, Coedge(edge, a > b)).section(it) }
    }

    private inner class Trim(val plane: Plane, val use: Coedge) {
        private val off = use.startVertex
        private val fixed = use.endVertex
        private val rise = off.position - fixed.position
        private val height = rise dot plane.frame.z

        fun section(wall: Face): Map<Edge, Coedge>? {
            val ends = incident(off).filter { it !== use.edge }
            val run = ends.singleOrNull { it in wall.edges } ?: return null
            val side = ends.singleOrNull { it !== run } ?: return null
            val curve = run.curve as? BSplineCurve
            return if (curve != null && side.curve is Line && matches(wall.surface as BSplineSurface, curve)) {
                cut(run, curve, side)
            } else {
                null
            }
        }

        private fun cut(run: Edge, curve: BSplineCurve, side: Edge): Map<Edge, Coedge>? {
            val at = root(curve, run) ?: return null
            val point = Vertex(curve.point(at))
            val line = side.curve as Line
            val t = line.parameter(point.position)
            val stays = if (side.startVertex === off) t < side.end else t > side.start
            val aligned = line.point(t).distanceTo(point.position) <= asked.linear
            val end = if (side.startVertex === off) side.start else side.end
            if (!stays || !aligned || line.point(t).distanceTo(line.point(end)) > fit.linear) return null
            val forward = run.startVertex === off
            val base = if (forward) curve.between(run.start, at) else curve.between(at, run.end)
            return projected(base, point, forward)?.let { arc ->
                mapOf(use.edge to arc, run to trimmed(run, point, at), side to trimmed(side, point, t))
            }
        }

        // Projection along parallel rulings is affine, so it preserves even the rational profile's weights.
        private fun projected(base: BSplineCurve, point: Vertex, forward: Boolean): Coedge? {
            val arc = base.copy(points = base.points.map { it - rise * (plane.signedDistance(it) / height) })
            val x = if (forward) fixed else point
            val y = if (forward) point else fixed
            val gap = maxOf(arc.points.first().distanceTo(x.position), arc.points.last().distanceTo(y.position))
            if (gap > asked.linear || arc.points.any { abs(plane.signedDistance(it)) > asked.linear }) return null
            return Coedge(Edge(arc, arc.from, arc.to, x, y), forward != use.forward)
        }

        private fun trimmed(edge: Edge, point: Vertex, t: Double): Coedge {
            val piece = if (edge.startVertex === off) {
                Edge(edge.curve, t, edge.end, point, edge.endVertex)
            } else {
                Edge(edge.curve, edge.start, t, edge.startVertex, point)
            }
            return Coedge(piece, true)
        }

        private fun matches(wall: BSplineSurface, curve: BSplineCurve): Boolean {
            if (wall.degreeV != 1 || wall.knotsU != curve.knots || wall.net.first().size != 2) return false
            if (wall.degreeU != curve.degree || abs(height) <= asked.linear) return false
            val i = if (curve.points.first().distanceTo(wall.net.first().first()) <= asked.linear) 0 else 1
            return curve.points.indices.all { j ->
                val row = wall.net[j]
                val weight = curve.weights?.get(j) ?: 1.0
                val same = wall.weights?.get(j)?.all { it == weight } ?: (weight == 1.0)
                val aligned = (row[i] - row[1 - i]).distanceTo(rise) <= asked.linear
                same && aligned && row[i].distanceTo(curve.points[j]) <= asked.linear
            }
        }

        private fun root(curve: BSplineCurve, run: Edge): Double? {
            val heights = curve.points.map { plane.signedDistance(it) }
            val rising = heights.zipWithNext().all { it.first <= it.second }
            val falling = heights.zipWithNext().all { it.first >= it.second }
            fun distance(t: Double) = plane.signedDistance(curve.point(t))
            if (!(rising || falling) || distance(run.start) * distance(run.end) >= 0.0) return null
            return monotoneRoot(::distance, run.start, run.end)
        }
    }
}
