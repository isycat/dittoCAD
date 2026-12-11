package dittocad.kernel.blend

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.boolean.coincident
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.withLoops

/**
 * A blended body where blends meet across a face they leave nothing of, as a rib's two top edges rounded by half its
 * width: their contacts on the face lie on one line, the face's edges between them have no length, and each joint made
 * its own corner where they meet. A corner a blend made at one place with another is one with it ([Vertex]); an edge of
 * no length is no edge; two edges between the same corners along one curve, each running through the other's middle,
 * are one; a face left bounded by nothing but such edges, each used both ways, is gone. Two blends of one surface left
 * sharing an edge there are one face, the round that fills the way between the walls: under the first's name,
 * answering to both. A body with no such place is [body] itself.
 */
internal class MetAcross(private val body: Body, private val made: Set<FaceName>, private val tolerance: Tolerance) {
    private val corners: Map<Vertex, Vertex> = run {
        val ends = { faces: List<Face> -> faces.flatMap { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) } }.distinct() }
        val blends = ends(body.facesCalledAny(made))
        // Corners fall in cells a tolerance wide: one within a tolerance of another lies in its cell or a neighbour.
        val cells = HashMap<Triple<Long, Long, Long>, MutableList<Vertex>>()
        val cellOf = { v: Vertex -> v.position.let { Triple(cell(it.x), cell(it.y), cell(it.z)) } }
        val nearest = { vertex: Vertex ->
            val (x, y, z) = cellOf(vertex)
            (-1L..1L).flatMap { i -> (-1L..1L).flatMap { j -> (-1L..1L).flatMap { k -> cells[Triple(x + i, y + j, z + k)].orEmpty() } } }
                .firstOrNull { it.position.distanceTo(vertex.position) <= tolerance.linear }
        }
        // Only where a blend made a corner do corners come together: two the body already had apart, as either end of
        // a file's sliver edge, stay apart.
        val welded = blends.associateWith { vertex -> nearest(vertex) ?: vertex.also { cells.getOrPut(cellOf(it)) { ArrayList() } += it } }
        ends(body.faces).associateWith { vertex -> welded[vertex] ?: nearest(vertex) ?: vertex }
    }

    private fun cell(value: Double): Long = kotlin.math.floor(value / tolerance.linear).toLong()

    /** The edges of the blends' faces: those that can lie along one another where blends meet across a face. */
    private val blendEdges: List<Edge> = body.facesCalledAny(made).flatMap { it.edges }.distinct()

    /** Where [edge]'s curve passes [p], within its span, or null where it does not pass it there. */
    private fun at(edge: Edge, p: Vec3): Double? {
        val t = edge.curve.parameter(p).let { t -> edge.curve.period?.let { wrapped(t, edge.start, it) } ?: t }
        return t.takeIf { it >= edge.start && it <= edge.end && edge.curve.point(it).distanceTo(p) <= tolerance.linear }
    }

    /**
     * [edge] in pieces at each corner of another blend edge along it: where one blend's contact runs on past the
     * end of another's along the same line, as a full round's along the wall a fillet runs on beside after it, the
     * two share only that part. Each piece runs between corners as they now are.
     */
    private val pieces: Map<Edge, List<Edge>> = blendEdges.associateWith { edge ->
        val inner = blendEdges.filter { other -> other !== edge && at(edge, other.midpoint) != null }
            .flatMap { listOf(it.startVertex, it.endVertex) }.map(corners::getValue).distinct()
            .filter { it !== corners.getValue(edge.startVertex) && it !== corners.getValue(edge.endVertex) }
            .mapNotNull { v -> at(edge, v.position)?.let { it to v } }
            .filter { (t, v) ->
                t > edge.start && t < edge.end && v.position.distanceTo(edge.startVertex.position) > tolerance.linear &&
                    v.position.distanceTo(edge.endVertex.position) > tolerance.linear
            }
            .sortedBy { it.first }
        if (inner.isEmpty()) return@associateWith listOf(edge)
        val ends = listOf(edge.start to corners.getValue(edge.startVertex)) + inner + (edge.end to corners.getValue(edge.endVertex))
        ends.zipWithNext { (a, from), (b, to) -> Edge(edge.curve, a, b, from, to) }
    }.filterValues { it.size > 1 }

    private val welded: Boolean = pieces.isNotEmpty() || corners.any { (vertex, kept) -> vertex !== kept }

    private val edges = HashMap<Edge, Coedge?>()
    private val keptEdges = ArrayList<Edge>()

    /** [edge] between the corners it now has, as one of the edges kept, or null where it has no length. */
    private fun keptUse(edge: Edge): Coedge? = edges.getOrPut(edge) {
        val (from, to) = corners.getValue(edge.startVertex) to corners.getValue(edge.endVertex)
        if (from === to && !edge.isClosed && edge.midpoint.distanceTo(from.position) <= tolerance.linear) return@getOrPut null
        // One edge only where each runs through the other's middle within its span: the two halves of a circle between
        // the same two corners lie on one curve and are two edges.
        val same = keptEdges.firstOrNull { other ->
            ((other.startVertex === from && other.endVertex === to) || (other.startVertex === to && other.endVertex === from)) &&
                at(edge, other.midpoint) != null && at(other, edge.midpoint) != null
        }
        when {
            same != null -> Coedge(same, same.startVertex === from)
            from === edge.startVertex && to === edge.endVertex -> Coedge(edge, true).also { keptEdges += edge }
            else -> Edge(edge.curve, edge.start, edge.end, from, to).also { keptEdges += it }.let { Coedge(it, true) }
        }
    }

    private fun kept(use: Coedge): List<Coedge> {
        val parts = pieces[use.edge] ?: listOf(use.edge)
        val uses = parts.mapNotNull(::keptUse)
        return if (use.forward) uses else uses.asReversed().map(Coedge::reversed)
    }

    /** [coedges] with each use followed straight back by the same edge taken out, as often as that leaves another. */
    private fun unspiked(coedges: List<Coedge>): List<Coedge> {
        val left = ArrayDeque<Coedge>()
        coedges.forEach { use ->
            if (left.lastOrNull()?.let { it.edge === use.edge && it.forward != use.forward } ==
                true
            ) {
                left.removeLast()
            } else {
                left.addLast(use)
            }
        }
        while (left.size > 1 && left.first().edge === left.last().edge && left.first().forward != left.last().forward) {
            left.removeFirst()
            left.removeLast()
        }
        return left.toList()
    }

    fun result(): Body {
        if (!welded) return body
        val faces = body.faces.mapNotNull { face ->
            val loops = face.loops.map { loop -> Loop(unspiked(loop.coedges.flatMap(::kept))) }.filter { it.coedges.isNotEmpty() }
            loops.takeIf { it.isNotEmpty() }?.let { face.withLoops(it) }
        }
        return Body(joined(faces), body.motion)
    }

    /** [faces] with each two blend faces of one surface that share an edge made one. */
    private fun joined(faces: List<Face>): List<Face> {
        val blends = faces.filter { it.name in made }
        val users = blends.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val pairs = users.values.filter {
            it.size == 2 && it[0] !== it[1] && coincident(it[0], it[1], tolerance) &&
                it[0].forward == it[1].forward
        }
        if (pairs.isEmpty()) return faces
        val group = HashMap<Face, MutableSet<Face>>()
        pairs.forEach { (a, b) ->
            val joint = (group[a].orEmpty() + group[b].orEmpty() + setOf(a, b)).toMutableSet()
            joint.forEach { group[it] = joint }
        }
        val simplifier = Simplifier(tolerance)
        val done = HashSet<Face>()
        return faces.flatMap { face ->
            val members = group[face] ?: return@flatMap listOf(face)
            if (face in done) return@flatMap emptyList()
            done += members
            val first = members.minBy { it.name }
            listOf(
                simplifier.mergedAs(members.toList(), first.name, members.flatMap { it.origins + it.name }.toSet())
                    ?: return@flatMap members.toList(),
            )
        }
    }
}
