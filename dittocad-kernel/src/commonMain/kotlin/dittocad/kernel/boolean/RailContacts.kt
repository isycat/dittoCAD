package dittocad.kernel.boolean

import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// Strips on opposite sides of one plane can meet only on the two rails in it.
internal fun onlyOnRails(one: Face, other: Face): Boolean {
    if (one.surface !is Ruled || other.surface !is Ruled) return false
    val first = leavesPlane(one) ?: return false
    val second = leavesPlane(other) ?: return false
    return first.first == second.first && first.second * second.second < 0.0
}

private fun leavesPlane(face: Face): Pair<Plane, Double>? {
    val strip = face.surface as? Ruled ?: return null
    val top = listOf(strip.first, strip.second).filterIsInstance<NormalFoot>().singleOrNull { it.surface is Plane } ?: return null
    val plane = top.surface as Plane
    val rim = top.edge as? Ellipse ?: return null
    if (!betweenRails(face, strip, rim.period) || !top.regularOn(rim)) return null
    return strip.leavingSide(top, plane, rim)?.let { plane to it }
}

private fun Ruled.leavingSide(top: NormalFoot, plane: Plane, rim: Ellipse): Double? {
    val far = if (top === first) second else first
    // The pole and first contact lie in the plane, so the cutter lifts opposite the wall cut.
    return when (far) {
        is NormalFoot -> far.side.takeIf { far.leaves(plane, rim) }
        is ChordSide -> far.cutFrom(top)?.takeIf { it.leaves(plane, rim) }?.let { -it.side }
        else -> null
    }
}

private fun ChordSide.cutFrom(top: NormalFoot): NormalFoot? {
    if (poleInside || !lift.isFinite() || lift <= 0.0) return null
    return (other as? NormalFoot)?.takeIf { contact === top && pole == top.edge }
}

private fun NormalFoot.isCutOf(rim: Ellipse): Boolean = edge == rim && abs(side) == 1.0 && distance.isFinite() && distance > 0.0

// The inward parallel reaches its first cusp at the ellipse's least radius of curvature.
private fun NormalFoot.regularOn(rim: Ellipse): Boolean = isCutOf(rim) && (side < 0.0 || distance * rim.major < rim.minor * rim.minor)

private fun NormalFoot.leaves(plane: Plane, rim: Ellipse): Boolean {
    val wall = surface as? Cylinder ?: return false
    // A normal chord of the ellipse has length at least twice its least radius of curvature.
    if (!isCutOf(rim) || !(distance * rim.major < 2 * rim.minor * rim.minor)) return false
    val crossing = intersect(plane, wall, Tolerance.DEFAULT) as? SurfaceIntersection.Curves ?: return false
    return crossing.curves.singleOrNull() == rim
}

private fun betweenRails(face: Face, strip: Ruled, period: Double): Boolean {
    val boundary = face.loops.singleOrNull()?.coedges ?: return false
    val a = boundary.singleOrNull { it.edge.curve === strip.first }?.edge ?: return false
    val b = boundary.singleOrNull { it.edge.curve === strip.second }?.edge ?: return false
    if (!a.spansWith(b, strip, period)) return false
    val ends = boundary.filter { it.edge !== a && it.edge !== b }
    if (ends.size != 2) return false
    fun joined(one: Vertex, other: Vertex) = ends.any { use ->
        val edge = use.edge
        val forward = edge.startVertex === one && edge.endVertex === other
        val backward = edge.endVertex === one && edge.startVertex === other
        edge.curve is Line && (forward || backward)
    }
    return joined(a.startVertex, b.startVertex) && joined(a.endVertex, b.endVertex)
}

private fun Edge.spansWith(other: Edge, strip: Ruled, period: Double): Boolean {
    if (isClosed || other.isClosed) return false
    if (start != other.start || end != other.end) return false
    val length = end - start
    return length > 0.0 && length < period && strip.within?.let { start in it && end in it } != false
}
