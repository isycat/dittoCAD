package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.withLoops

// Where two edges end together, trim the new round's trace back to them after the last cut.
internal fun Body.trimmedRims(names: Set<FaceName>, tolerance: Tolerance): Body {
    val traces = facesCalledAny(names).flatMap(Face::edges).distinct().filter {
        (it.curve is IntersectionCurve || it.curve is Ellipse) && it.endGap > Tolerance.DEFAULT.linear
    }
    val trimmed = traces.flatMap { edge ->
        listOf(edge.startVertex, edge.endVertex).mapNotNull { corner -> trimAt(edge, corner)?.let { corner to it } }
    }.toMap()
    if (trimmed.isEmpty()) return this
    val changed = trimmed.keys.flatMap(::edgesEnding).distinct().associateWith { edge ->
        val start = trimmed[edge.startVertex]
        val end = trimmed[edge.endVertex]
        val from = start?.takeIf { it.trace === edge }?.at ?: edge.start
        val to = end?.takeIf { it.trace === edge }?.at ?: edge.end
        Edge(edge.curve, from, to, start?.vertex ?: edge.startVertex, end?.vertex ?: edge.endVertex)
    }
    val faces = changed.keys.flatMap(::facesOn).distinct().associateWith { face ->
        val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(changed[it.edge] ?: it.edge, it.forward) }) }
        listOf(face.withLoops(loops))
    }
    val result = carriedBody(this, faces, emptyList())
    return if (BodyCheck.soundSince(result, listOf(this), tolerance)) result else this
}

private class Trim(val trace: Edge, val at: Double, val vertex: Vertex)

private fun Body.trimAt(edge: Edge, corner: Vertex): Trim? {
    val stop = if (edge.startVertex === corner) edge.start else edge.end
    val before = edge.curve.point(stop).distanceTo(corner.position)
    if (before <= Tolerance.DEFAULT.linear) return null
    val together = sharedEnd(edge, corner) ?: return null
    return trimTo(edge, corner, together, before)
}

private fun Body.sharedEnd(edge: Edge, corner: Vertex): Vec3? {
    val other = edgesEnding(corner).filterNot { it === edge }
    if (other.size != 2 || other.any { it.isClosed } || edge.isClosed) return null
    val (a, b) = other.map { it.curve.point(if (it.startVertex === corner) it.start else it.end) }
    if (a.distanceTo(b) > Tolerance.DEFAULT.linear) return null
    return (a + b) / 2.0
}

private fun trimTo(edge: Edge, corner: Vertex, together: Vec3, before: Double): Trim? {
    val gap = together.distanceTo(corner.position)
    if (gap <= Tolerance.DEFAULT.linear) return null
    val t = edge.parameterOf(together)
    val mid = (edge.start + edge.end) / 2
    val shorter = if (edge.startVertex === corner) t > edge.start && t < mid else t < edge.end && t > mid
    if (!shorter) return null
    val on = edge.curve.point(t)
    val missed = on.distanceTo(together)
    return Trim(edge, t, Vertex(together)).takeIf { missed < gap && missed < before }
}
