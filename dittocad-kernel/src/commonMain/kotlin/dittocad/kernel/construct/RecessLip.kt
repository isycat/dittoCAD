package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

// Where a drafted recess opens, the ends of its offset walls meet the opening plane, not separate normal sections.
internal class RecessLip(
    private val body: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val nearby: (Aabb, Double) -> List<Edge> = body::edgesMeeting,
) {
    private companion object {
        const val CORNERS = 4
    }

    private class Strip(val face: Face, val near: Coedge, val far: Coedge, val flank: Face)

    fun trimmed(opening: Face): Body? {
        val plane = opening.surface as? Plane ?: return null
        val ring = opening.loops.singleOrNull { loop -> loop.coedges.all { it.edge.curve is Line } } ?: return null
        val strips = ring.coedges.map { strip(it, opening) ?: return null }
        return close(strips, plane, opening)
    }

    private fun close(strips: List<Strip>, plane: Plane, opening: Face): Body? {
        val joins = strips.flatMap { it.face.edges - it.near.edge - it.far.edge }.groupingBy { it }.eachCount()
        val flanks = strips.map { it.flank }.toSet()
        if (joins.size != strips.size || joins.values.any { it != 2 } || flanks.size != strips.size) return null
        val far = strips.map { it.far.edge }.toSet()
        val seams = LinkedHashMap<Vertex, Edge>()
        val moved = LinkedHashMap<Vertex, Vertex>()
        strips.map { it.far.startVertex }.forEach { corner ->
            val seam = body.edgesEnding(corner).singleOrNull { it !in far && it !in joins }
                ?.takeIf { it.curve is Line && body.facesOn(it).all(flanks::contains) } ?: return null
            seams[corner] = seam
            clipped(corner, seam, plane)?.let { moved[corner] = it }
        }
        return if (moved.size == strips.size) replace(strips, seams.values + far, moved, opening) else null
    }

    private fun strip(use: Coedge, opening: Face): Strip? {
        val edge = use.edge
        val normal = opening.normalAt(edge.midpoint)
        val line = (use.endVertex.position - use.startVertex.position).normalized()
        val rim = nearby(Aabb(edge.midpoint, edge.midpoint), fit.linear).singleOrNull { it.matches(edge) } ?: return null
        val faces = body.facesOn(rim)
        val side = faces.singleOrNull { (it.normalAt(rim.midpoint) dot normal) > fit.angular } ?: return null
        val out = side.normalAt(rim.midpoint)
        val face = faces.singleOrNull { it !== side }
            ?.takeIf { it.surface is Plane && side.surface is Plane && (out dot (line cross normal)) < -fit.angular }
        return face?.let { opposite(it, rim, -out) }
    }

    private fun opposite(face: Face, rim: Edge, inward: Vec3): Strip? {
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        if (uses.size != CORNERS || uses.any { it.edge.curve !is Line }) return null
        val near = uses.singleOrNull { it.edge === rim } ?: return null
        val far = uses.singleOrNull { it.startVertex !== near.endVertex && it.endVertex !== near.startVertex && it.edge !== rim }
            ?: return null
        val flank = body.facesOn(far.edge).singleOrNull { it !== face } ?: return null
        val offset = flank.surface as? Plane ?: return null
        if ((flank.normalAt(far.edge.midpoint) - inward).length > fit.angular) return null
        if (abs(offset.signedDistance(rim.midpoint + inward * wall)) > fit.linear) return null
        return Strip(face, near, far, flank)
    }

    private fun Edge.matches(edge: Edge): Boolean {
        fun near(a: Vertex, b: Vertex) = a.position.distanceTo(b.position) <= fit.linear
        if (curve !is Line) return false
        return (near(startVertex, edge.startVertex) && near(endVertex, edge.endVertex)) ||
            (near(startVertex, edge.endVertex) && near(endVertex, edge.startVertex))
    }

    private fun clipped(at: Vertex, seam: Edge, plane: Plane): Vertex? {
        val end = if (seam.startVertex === at) seam.endVertex else seam.startVertex
        val a = plane.signedDistance(at.position)
        val b = plane.signedDistance(end.position)
        if (a * b >= 0.0 || minOf(abs(a), abs(b)) <= fit.linear) return null
        return Vertex(at.position + (end.position - at.position) * (a / (a - b)))
    }

    private fun replace(strips: List<Strip>, edges: Collection<Edge>, moved: Map<Vertex, Vertex>, opening: Face): Body? {
        val ends = edges.associateWith { (moved[it.startVertex] ?: it.startVertex) to (moved[it.endVertex] ?: it.endVertex) }
        val turned = ends.any { (edge, now) ->
            ((now.second.position - now.first.position) dot (edge.endVertex.position - edge.startVertex.position)) <= 0.0
        }
        if (turned) return null
        val replacements = ends.mapValues { (_, now) -> straightEdge(now.first, now.second) }
        fun changed(use: Coedge) = replacements[use.edge]?.let { Coedge(it, use.forward) } ?: use
        val rings = listOf(strips.map { changed(it.far) }, strips.map { it.near })
            .mapNotNull { chainedLoops(it, emptyList())?.singleOrNull() }
        if (rings.size != 2) return null
        val origins = strips.flatMapTo(mutableSetOf()) { it.face.origins }
        val lip = Face(opening.surface, !opening.forward, rings, strips.first().face.name, origins)
        val walls = strips.associate { strip ->
            val face = strip.flank
            face to listOf(face.withLoops(face.loops.map { Loop(it.coedges.map(::changed)) }))
        }
        val removed = strips.associate { it.face to emptyList<Face>() }
        val made = carriedBody(body, walls + removed, listOf(lip))
        return made.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }
}
