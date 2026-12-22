package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.contactWith
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.withLoops

// A corner running through a torus cuts its rim twice and meets its trimmed face at the third edge.
internal class RimCrossings(private val body: Body, private val tolerance: Tolerance) {
    private val borders = RoundBorders(tolerance)

    private fun across(edge: Edge, face: Face) = body.facesOn(edge).singleOrNull { it !== face }

    fun joined(pairs: Sequence<Pair<Edge, Edge>>): Body? {
        val cuts = LinkedHashMap<Edge, Cut>()
        for ((side, rim) in pairs) {
            val prior = cuts[rim]
            if (prior == null) {
                cuts[rim] = atRim(side, rim) ?: return null
            } else if (side !in prior.sides) {
                return null
            }
        }
        return joined(cuts.values.toList())
    }

    private fun atRim(edge: Edge, rim: Edge): Cut? {
        val wall = body.facesOn(edge).singleOrNull { it in body.facesOn(rim) } ?: return null
        val stop = across(rim, wall)?.takeIf { it.surface is Torus } ?: return null
        val supported = wall.surface is Cone || wall.surface is Plane
        return if (supported && smoothAlong(rim, wall, stop, tolerance)) {
            Clip(wall, rim, stop).at(edge)
        } else {
            null
        }
    }

    private class Cut(val sides: Set<Edge>, val edges: Map<Edge, List<Edge>>, val added: Map<Face, List<Edge>>)

    private inner class Clip(private val wall: Face, private val rim: Edge, private val stop: Face) {
        fun at(edge: Edge): Cut? = listOf(edge.startVertex, edge.endVertex).mapNotNull(::atCorner).singleOrNull()

        private fun atCorner(corner: Vertex): Cut? {
            val parts = body.edgesEnding(corner)
            val sides = parts.filter { wall in body.facesOn(it) }
            val end = parts.singleOrNull { it !in sides } ?: return null
            val neighbours = body.facesOn(end)
            val flank = neighbours.singleOrNull { it.surface is Plane }
            val roll = neighbours.singleOrNull { it.surface is Cylinder || it.surface is Pipe }
            return if (sides.size == 2 && flank != null && roll != null) cut(corner, sides, end) else null
        }

        private fun cut(corner: Vertex, sides: List<Edge>, end: Edge): Cut? {
            val hits = sides.map { meet(it) ?: return null }
            val kept = split(hits) ?: return null
            return end.contactWith(stop.surface, tolerance).parameters.map(end.curve::point)
                .singleOrNull { stop.holds(it, tolerance) }?.let { finish(corner, hits, kept, end, Vertex(it)) }
        }

        private fun meet(side: Edge): Hit? {
            val face = across(side, wall) ?: return null
            val t = rim.contactWith(face.surface, tolerance).parameters.singleOrNull { u ->
                side.passing(rim.curve.point(u), tolerance.linear) != null
            } ?: return null
            return Hit(side, face, t, Vertex(rim.curve.point(t)))
        }

        private fun split(hits: List<Hit>): List<Edge>? {
            val (low, high) = hits.sortedBy { it.t }
            val apart = low.vertex.position.distanceTo(high.vertex.position) > tolerance.linear
            if (low.t <= rim.start || high.t >= rim.end || !apart) return null
            return listOf(
                Edge(rim.curve, rim.start, low.t, rim.startVertex, low.vertex),
                Edge(rim.curve, high.t, rim.end, high.vertex, rim.endVertex),
            )
        }

        private fun finish(corner: Vertex, hits: List<Hit>, kept: List<Edge>, end: Edge, tip: Vertex): Cut? {
            val ends = hits.associate { it.side to it.vertex } + (end to tip)
            val clips = ends.mapValues { (edge, vertex) -> listOf(clipped(edge, corner, vertex) ?: return null) }
            val seams = hits.associate { it.face to listOf(seam(it, tip) ?: return null) }
            val added = seams + (stop to seams.values.flatten()) + (wall to emptyList())
            return Cut(hits.map { it.side }.toSet(), clips + (rim to kept), added)
        }

        private fun seam(hit: Hit, tip: Vertex): Edge? {
            val curve = borders.crossing(hit.face.surface, stop.surface, hit.vertex, tip) ?: return null
            return borders.between(curve, hit.vertex, tip)?.edge?.takeIf { stop.holds(it.midpoint, tolerance) }
        }
    }

    private class Hit(val side: Edge, val face: Face, val t: Double, val vertex: Vertex)

    private fun clipped(edge: Edge, corner: Vertex, vertex: Vertex): Edge? {
        val t = edge.passing(vertex.position, tolerance.linear) ?: return null
        return if (edge.startVertex === corner) {
            Edge(edge.curve, t, edge.end, vertex, edge.endVertex)
        } else {
            Edge(edge.curve, edge.start, t, edge.startVertex, vertex)
        }
    }

    // Two rims can trim opposite ends of the same edge. Only their common interval remains.
    private fun betweenEnds(edge: Edge, trims: List<List<Edge>>): List<Edge>? {
        if (trims.size != 2 || trims.any { it.size != 1 }) return null
        val (left, right) = trims.flatten().sortedBy { it.start }
        val opposite = left.startVertex === edge.startVertex && right.endVertex === edge.endVertex
        val apart = right.startVertex.position.distanceTo(left.endVertex.position) > tolerance.linear
        return if (opposite && apart && right.start < left.end) {
            listOf(Edge(edge.curve, right.start, left.end, right.startVertex, left.endVertex))
        } else {
            null
        }
    }

    private fun joined(cuts: List<Cut>): Body? {
        val pieces = cuts.flatMap { it.edges.entries }.groupBy({ it.key }, { it.value })
        val replaced = pieces.mapValues { (edge, trims) -> trims.singleOrNull() ?: betweenEnds(edge, trims) ?: return null }
        val near = cuts.flatMap { it.added.entries }.groupBy({ it.key }, { it.value })
        val changed = near.mapValues { (face, seams) ->
            val uses = face.loops.flatMap { it.coedges }.flatMap { use ->
                replaced[use.edge]?.map { Coedge(it, use.forward) } ?: listOf(use)
            }
            val loops = chainedLoops(uses, seams.flatten()) ?: return null
            listOf(face.withLoops(loops))
        }
        return carriedBody(body, changed, emptyList())
    }
}
