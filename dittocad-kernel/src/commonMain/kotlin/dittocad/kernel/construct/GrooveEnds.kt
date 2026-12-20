package dittocad.kernel.construct

import dittocad.kernel.check.Finding
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.contactWith
import dittocad.kernel.topology.withLoops

internal class GrooveEnds(private val body: Body, private val tolerance: Tolerance) {
    private val borders = RoundBorders(tolerance)

    fun joined(move: SurfaceMove, unmet: Set<Vertex>, incident: (Vertex) -> List<Face>): Pair<Body, Set<Edge>>? {
        if (move !is OffsetMove || !move.closing) return null
        return unmet.firstNotNullOfOrNull { at -> incident(at).firstNotNullOfOrNull { closed(it, move, unmet) } }
    }

    private fun closed(flat: Face, move: OffsetMove, unmet: Set<Vertex>): Pair<Body, Set<Edge>>? {
        if (flat.surface !is Plane || flat.edges.size != 2 || flat.loops.size != 1) return null
        val use = flat.loops.single().coedges.singleOrNull { it.edge.curve is Line } ?: return null
        if (use.startVertex !in unmet || use.endVertex !in unmet) return null
        val round = beside(flat, use.edge)?.takeIf { it.surface is Cylinder && !it.forward } ?: return null
        val rim = beside(flat, flat.edges.single { it !== use.edge })?.takeIf { it.surface is Cone && it.forward } ?: return null
        if (move.distanceOf(round) != move.distanceOf(flat) || !smoothAlong(use.edge, flat, round, tolerance)) return null
        return if (outside(flat, use, move, move.surfaceOf(rim) as Cone)) joinedRound(flat, round, rim, use) else null
    }

    private fun joinedRound(flat: Face, round: Face, rim: Face, use: Coedge): Pair<Body, Set<Edge>>? {
        val sides = round.edges.filter { rim in body.facesOn(it) }.takeIf { it.size == 2 } ?: return null
        val ends = sides.map { edge ->
            listOf(edge.startVertex, edge.endVertex).singleOrNull { it !== use.startVertex && it !== use.endVertex } ?: return null
        }
        val step = (ends.last().position - ends.first().position).takeIf { it.length > tolerance.linear } ?: return null
        // Only the ends determine the new adjacency. Resurfacing traces the seam on the moved surfaces.
        val join = Edge(Line(ends.first().position, step.normalized()), 0.0, step.length, ends.first(), ends.last())
        val removed = (sides + flat.edges).toSet()
        val remade = listOf(rim, round).associateWith { face ->
            val kept = face.loops.flatMap { it.coedges }.filterNot { it.edge in removed }
            listOf(face.withLoops(chainedLoops(kept, listOf(join)) ?: return null))
        }
        return carriedBody(body, remade + (flat to emptyList()), emptyList(), passing = true) to setOf(join)
    }

    private fun beside(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    // The cone's supporting plane at the nearest radius separates the entire flat beyond the tangent line.
    private fun outside(flat: Face, use: Coedge, move: OffsetMove, cone: Cone): Boolean {
        val along = (use.edge.curve as Line).direction * if (use.forward) 1.0 else -1.0
        if ((along dot cone.frame.z) != 0.0) return false
        val normal = flat.normalAtMiddleOf(use.edge)
        val point = use.edge.midpoint + normal * move.distanceOf(flat)
        val near = point + along * ((cone.frame.origin - point) dot along)
        return cone.signedDistance(near) > tolerance.linear && (cone.gradient(near) dot (normal cross along)) > tolerance.angular
    }

    fun checked(move: SurfaceMove, check: (Body) -> List<Finding>): Pair<Body, List<Finding>> {
        val findings = check(body)
        val first = findings.firstOrNull()
        val repaired = if (first != null && move is OffsetMove && move.closing) outcomeOf { crossed(first) }.orNull() else null
        return if (repaired == null) body to findings else repaired to check(repaired)
    }

    private fun crossed(finding: Finding): Body? {
        val faces = finding.faces.map { body.facesCalled(it).singleOrNull() ?: return null }
        return crossed(faces, null)
    }

    private fun crossed(faces: List<Face>, pair: Set<Edge>?): Body? {
        val wall = faces.singleOrNull { it.surface is Cylinder && it.forward }
        val rim = faces.singleOrNull { it.surface is Cone && it.forward }
        val flat = faces.singleOrNull { it.surface is Plane }
        return if (wall != null && rim != null && flat != null) {
            if (faces.toSet() == setOf(wall, rim, flat)) crossed(wall, rim, flat, pair) else null
        } else {
            null
        }
    }

    // The lip and the ring bound separate loops until the growing wall carries them across each other.
    fun grown(first: Edge, second: Edge, incident: (Edge) -> List<Face> = body::facesOn): Body? {
        val one = incident(first)
        val two = incident(second)
        val wall = one.singleOrNull { it in two && it.surface is Cylinder && it.forward } ?: return null
        val pair = setOf(first, second)
        val separate = wall.loops.count { loop -> loop.coedges.any { it.edge in pair } } == 2
        return if (separate) crossed((one + two).distinct(), pair) else null
    }

    private fun crossed(wall: Face, rim: Face, flat: Face, pair: Set<Edge>?): Body? {
        val lip = flat.edges.singleOrNull { it.curve is Ellipse && wall in body.facesOn(it) } ?: return null
        val cuts = lip.contactWith(rim.surface, tolerance).parameters.map { Vertex(lip.curve.point(it)) }
            .takeIf { it.size == 2 && it.first().position.distanceTo(it.last().position) > tolerance.linear } ?: return null
        val ring = rim.edges.singleOrNull { edge ->
            edge.curve is Circle && wall in body.facesOn(edge) && cuts.all { edge.distanceTo(it.position) <= tolerance.linear }
        } ?: return null
        val parts = listOf(lip to rim, ring to flat).associate { (edge, limit) -> edge to (split(edge, cuts, limit) ?: return null) }
        return if (pair == null || parts.keys == pair) joined(wall, rim, flat, cuts, parts) else null
    }

    private fun joined(wall: Face, rim: Face, flat: Face, cuts: List<Vertex>, parts: Map<Edge, List<Edge>>): Body? {
        val curve = borders.crossing(rim.surface, flat.surface, cuts.first(), cuts.last()) ?: return null
        val seam = borders.between(curve, cuts.first(), cuts.last())?.edge ?: return null
        if (wall.surface.signedDistance(seam.midpoint) >= -tolerance.linear) return null
        val changes = listOf(wall, rim, flat).associateWith { face ->
            val kept = face.loops.flatMap { it.coedges }.flatMap { use ->
                parts[use.edge]?.map { Coedge(it, use.forward) } ?: listOf(use)
            }
            val loops = chainedLoops(kept, if (face === wall) emptyList() else listOf(seam)) ?: return null
            listOf(face.withLoops(loops))
        }
        return carriedBody(body, changes, emptyList())
    }

    private fun split(edge: Edge, cuts: List<Vertex>, limit: Face): List<Edge>? {
        val curve = edge.curve
        val period = curve.period ?: return null
        val (a, b) = cuts.map { wrapped(curve.parameter(it.position), edge.start, period) to it }.sortedBy { it.first }
        if (a.first <= edge.start || b.first >= edge.end || a.first >= b.first) return null
        val gap = limit.surface.signedDistance(curve.point((a.first + b.first) / 2))
        return listOf(
            Edge(curve, edge.start, a.first, edge.startVertex, a.second),
            Edge(curve, b.first, edge.end, b.second, edge.endVertex),
        ).takeIf { (if (limit.forward) gap else -gap) > tolerance.linear }
    }
}
