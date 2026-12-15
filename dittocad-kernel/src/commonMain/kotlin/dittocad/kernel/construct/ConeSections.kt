package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

// A file's circular arc through three points on an oblique cone section can leave the cone between those points.
internal fun Body.coneSections(seed: Face, distance: Double, tolerance: Tolerance): Body? {
    val walls = facesBeside(seed).filter { it.surface is Cone }
    val arcs = walls.flatMap { wall ->
        wall.edgeTree.where { it.overlaps(seed.bounds, abs(distance) + tolerance.linear) }.map { wall.edges[it] }
    }.distinct().filter { it.curve is Circle && !it.isClosed }
    val sections = arcs.mapNotNull { edge -> section(edge, tolerance)?.let { edge to it } }.toMap()
    if (sections.isEmpty()) return null
    val changed = sections.keys.flatMap(::facesOn).distinct().associateWith { face ->
        val loops = face.loops.map { loop ->
            val uses = loop.coedges.map { use ->
                sections[use.edge]?.let { if (use.forward) it else it.reversed() } ?: use
            }
            Loop(uses)
        }
        listOf(face.withLoops(loops))
    }
    return carriedBody(this, changed, emptyList()).takeIf { BodyCheck.soundSince(it, listOf(this), tolerance) }
}

private fun Body.section(edge: Edge, tolerance: Tolerance): Coedge? {
    val faces = facesOn(edge)
    if (faces.size != 2 || faces.none { it.surface is Plane }) return null
    val meeting = intersect(faces.first().surface, faces.last().surface, tolerance, edge.bounds)
    val curve = (meeting as? SurfaceIntersection.Curves)?.curves?.singleOrNull() ?: return null
    return curve.takeUnless { it is Circle }?.betweenEnds(edge, tolerance)
}

private fun Curve.betweenEnds(edge: Edge, tolerance: Tolerance): Coedge? {
    val forward = (derivative(parameter(edge.startVertex.position)) dot edge.curve.derivative(edge.start)) > 0.0
    val from = if (forward) edge.startVertex else edge.endVertex
    val to = if (forward) edge.endVertex else edge.startVertex
    val start = parameter(from.position)
    val raw = parameter(to.position)
    val end = period?.let { wrapped(raw, start, it) } ?: raw
    val gap = maxOf(point(start).distanceTo(from.position), point(end).distanceTo(to.position))
    if (end <= start || gap > tolerance.linear) return null
    val section = Edge(this, start, end, from, to)
    return Coedge(section, forward).takeIf { section.withinSpan(listOf(parameter(edge.midpoint))).isNotEmpty() }
}
