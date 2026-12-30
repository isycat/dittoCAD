package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

/** Edges checked when looking for shared sector edges at a corner: work, counted and never timed. */
internal object SectorEdgesWork {
    var edgeChecks = 0L
}

internal class SectorSide(val face: Face, val edge: Edge)

internal class SectorEnd(val wall: Face, val upper: Edge, val lower: Edge, val at: Vertex)

internal class SectorCorner(val side: SectorEnd, val top: Edge, val bottom: Edge, val point: Vertex)

internal class SectorEdges(val body: Body, val tolerance: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    val borders = RoundBorders(tolerance)
    val fine = tolerance.linear

    fun beside(face: Face, edge: Edge) = adjacent(edge).singleOrNull { it !== face }

    fun around(face: Face): List<SectorSide>? {
        if (face.loops.size != 1) return null
        val sides = face.edges.map { edge -> SectorSide(beside(face, edge) ?: return null, edge) }
        return sides.takeIf { it.distinctBy(SectorSide::face).size == it.size }
    }

    fun flatWall(face: Face, cone: Cone): Boolean {
        val plane = face.surface as? Plane ?: return false
        return abs(plane.frame.z dot cone.frame.z) <= tolerance.angular
    }

    fun cap(side: SectorSide, cone: Cone): Boolean {
        val plane = side.face.surface as? Plane ?: return false
        val circle = side.edge.curve as? Circle ?: return false
        return (plane.frame.z cross cone.frame.z).length <= tolerance.angular &&
            cone.frame.offAxis(circle.frame.origin) <= fine && side.edge.end - side.edge.start < PI &&
            (side.face.normalAtMiddleOf(side.edge) dot cone.frame.z) * cone.slope < 0.0
    }

    fun shared(a: Edge, b: Edge) = listOf(a.startVertex, a.endVertex).singleOrNull { it === b.startVertex || it === b.endVertex }

    private fun between(at: Vertex, a: Face, b: Face) = a.edges.singleOrNull { edge ->
        SectorEdgesWork.edgeChecks++
        if (edge.startVertex !== at && edge.endVertex !== at) return@singleOrNull false
        val pair = adjacent(edge)
        a in pair && b in pair
    }

    fun end(flat: Face, tip: Face, wall: Face, upper: Vertex, lower: Vertex): SectorEnd? {
        val top = between(upper, wall, flat)?.takeIf { it.curve is Circle } ?: return null
        val bottom = between(lower, wall, tip)?.takeIf { it.curve is Line } ?: return null
        return SectorEnd(wall, top, bottom, lower)
    }

    fun corner(flat: SectorSide, tip: SectorSide, side: SectorSide): SectorCorner? {
        val p = shared(side.edge, flat.edge) ?: return null
        val q = shared(side.edge, tip.edge) ?: return null
        if (side.face.surface is Plane) return flatCorner(flat, tip, side, p, q)
        return end(flat.face, tip.face, side.face, p, q)?.let { extend(it, p, flat.face.surface as Plane) }
    }

    // The top edge of the flat wall starts at its old corner where another bevel meets the cap.
    private fun flatCorner(flat: SectorSide, tip: SectorSide, side: SectorSide, p: Vertex, q: Vertex): SectorCorner? {
        val post = between(q, side.face, tip.face)?.takeIf { it.curve is Line } ?: return null
        if (between(p, side.face, flat.face) != null) return null
        return continued(flat, side, p, q, post)
    }

    private fun continued(flat: SectorSide, side: SectorSide, p: Vertex, q: Vertex, post: Edge): SectorCorner? {
        val plane = flat.face.surface as Plane
        val next = Vertex(q.position - plane.frame.z * plane.signedDistance(q.position))
        val delta = next.position - p.position
        if (delta.length <= fine || abs(side.face.surface.signedDistance(next.position)) > fine) return null
        val upper = Edge(Line(p.position, delta.normalized()), 0.0, delta.length, p, next)
        val lower = replaced(post, q, next) ?: return null
        return SectorCorner(SectorEnd(side.face, side.edge, post, q), upper, lower, next)
    }

    private fun extend(end: SectorEnd, p: Vertex, plane: Plane): SectorCorner? {
        val q = end.at.position
        val v = Vertex(q - plane.frame.z * plane.signedDistance(q))
        val top = replaced(end.upper, p, v) ?: return null
        val bottom = replaced(end.lower, end.at, v) ?: return null
        return SectorCorner(end, top, bottom, v)
    }

    fun replaced(old: Edge, was: Vertex, now: Vertex): Edge? {
        val a = if (old.startVertex === was) now else old.startVertex
        val b = if (old.endVertex === was) now else old.endVertex
        val curve = old.curve
        if (curve.point(curve.parameter(now.position)).distanceTo(now.position) > fine) return null
        return borders.between(curve, a, b, old)?.edge
    }

    fun change(face: Face, gone: Set<Edge>, made: List<Edge>): Face? {
        val old = face.loops.singleOrNull { loop -> loop.coedges.any { it.edge in gone } } ?: return null
        val kept = old.coedges.filter { it.edge !in gone }
        val loop = if (kept.isEmpty()) {
            outcomeOf { closedLoop(made, face.surface, face.forward) }.orNull()
        } else {
            chainedLoops(kept, made)?.singleOrNull()
        } ?: return null
        return face.withLoops(face.loops.map { if (it === old) loop else it })
    }

    fun built(changes: Map<Face, List<Face>>, appended: List<Face>): Body? {
        val made = carriedBody(body, changes, appended)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }
}

internal fun SectorEdges.axial(face: Face, cone: Cone): Boolean {
    val cylinder = face.surface as? Cylinder ?: return false
    return face.forward && (cylinder.frame.z cross cone.frame.z).length <= tolerance.angular
}

internal fun SectorEdges.coaxial(face: Face, cone: Cone): Boolean {
    val cylinder = face.surface as? Cylinder ?: return false
    return axial(face, cone) && cone.frame.offAxis(cylinder.frame.origin) <= fine
}
