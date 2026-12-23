package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class OpeningCorners(private val source: Body, private val cut: Body, private val fit: Tolerance) {
    private val precision = Tolerance.DEFAULT

    fun trimmed(open: Set<FaceName>, incident: (Vertex) -> List<Edge> = cut::edgesEnding): Body {
        if (fit.linear <= precision.linear) return cut
        val changes = cut.facesAnsweringAny(open).flatMap { face ->
            val plane = face.surface as? Plane ?: return@flatMap emptyList()
            face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().mapNotNull { v ->
                val gap = abs(plane.signedDistance(v.position))
                if (gap > precision.linear && gap <= fit.linear) crossing(face, plane, v, incident(v)) else null
            }
        }
        val count = changes.flatten().groupingBy { it.first }.eachCount()
        val unique = changes.filter { group -> group.all { count[it.first] == 1 } }.flatten().toMap()
        if (unique.isEmpty()) return cut
        val replaced = unique.keys.flatMap(cut::facesOn).distinct().associateWith { face ->
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(unique[it.edge] ?: it.edge, it.forward) }) }
            listOf(face.withLoops(loops))
        }
        return carriedBody(cut, replaced, emptyList())
    }

    private fun crossing(face: Face, plane: Plane, v: Vertex, ends: List<Edge>): List<Pair<Edge, Edge>>? {
        val stem = ends.singleOrNull { face !in cut.facesOn(it) }
        val fresh = ends.size == 3 && ends.none { it.isClosed || source.holds(it) }
        val line = stem?.curve as? Line ?: return null
        val walls = cut.facesOn(stem)
        val bore = walls.singleOrNull { it.surface is Cylinder }
        val flat = walls.singleOrNull { it.surface is Plane }
        val side = ends.singleOrNull { it !== stem && flat != null && flat in cut.facesOn(it) }
        val arc = ends.singleOrNull { it !== stem && bore != null && bore in cut.facesOn(it) }
        val slope = line.direction dot plane.frame.z
        val transverse = side?.curve is Line && abs(slope) > precision.angular
        if (!fresh || !transverse || arc == null) return null
        // At a shallow crossing the travel along the line exceeds the error normal to the opening.
        val to = Vertex(line.point(-plane.signedDistance(line.origin) / slope))
        val meets = (walls + face).all { abs(it.surface.signedDistance(to.position)) <= precision.linear }
        return if (meets) move(ends, arc, v, to) else null
    }

    private fun move(ends: List<Edge>, arc: Edge, v: Vertex, to: Vertex): List<Pair<Edge, Edge>>? {
        val radius = when (val curve = arc.curve) {
            is Ellipse -> curve.major
            is Circle -> curve.radius
            else -> return null
        }
        val moved = ends.mapNotNull { edge -> trim(edge, v, to)?.let { edge to it } }
        if (moved.size != ends.size) return null
        val interval = moved.single { it.first === arc }.second
        val angle = abs(interval.start - arc.start) + abs(interval.end - arc.end)
        val box = Aabb.of(listOf(to.position, v.position))
        val reach = maxOf(radius * angle, fit.linear)
        return moved.takeIf { cut.edgesMeeting(box, reach).all { it in ends } }
    }

    private fun trim(edge: Edge, v: Vertex, to: Vertex): Edge? {
        val curve = edge.curve
        val first = edge.startVertex === v
        val t = if (first) edge.start else edge.end
        val raw = curve.parameter(to.position)
        val u = curve.period?.let { wrapped(raw, t - it / 2.0, it) } ?: raw
        val start = if (first) u else edge.start
        val end = if (first) edge.end else u
        val span = end - start
        if (span <= 0.0 || span >= (curve.period ?: Double.POSITIVE_INFINITY)) return null
        if (curve.point(t).distanceTo(v.position) > fit.linear || curve.point(u).distanceTo(to.position) > precision.linear) return null
        return Edge(curve, start, end, if (first) to else edge.startVertex, if (first) edge.endVertex else to)
    }
}
