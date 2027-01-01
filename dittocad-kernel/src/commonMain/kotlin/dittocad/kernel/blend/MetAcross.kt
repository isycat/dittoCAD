package dittocad.kernel.blend

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.boolean.coincident
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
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
    private val ends = { faces: List<Face> ->
        faces.flatMap { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) } }.distinct()
    }

    // Corners fall in cells a tolerance wide: one within a tolerance of another lies in its cell or a neighbour.
    private val cells = LinkedHashMap<Triple<Long, Long, Long>, MutableList<Vertex>>()

    private fun cellOf(v: Vertex): Triple<Long, Long, Long> = v.position.let { Triple(cell(it.x), cell(it.y), cell(it.z)) }

    private fun nearest(vertex: Vertex): Vertex? {
        val (x, y, z) = cellOf(vertex)
        for (i in -1L..1L) {
            val hit = nearestInSlice(x + i, y, z, vertex)
            if (hit != null) return hit
        }
        return null
    }

    private fun nearestInSlice(x: Long, y: Long, z: Long, vertex: Vertex): Vertex? {
        for (j in -1L..1L) {
            for (k in -1L..1L) {
                val hit = matchIn(cells[Triple(x, y + j, z + k)], vertex)
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun matchIn(bucket: List<Vertex>?, vertex: Vertex): Vertex? {
        if (bucket == null) return null
        for (candidate in bucket) {
            if (candidate.position.distanceTo(vertex.position) <= tolerance.linear) return candidate
        }
        return null
    }

    /** The corners of the blends' faces, each with the one it is welded to. */
    private val blendCorners: Map<Vertex, Vertex> =
        // Only where a blend made a corner do corners come together: two the body already had apart, as either end of
        // a file's sliver edge, stay apart.
        ends(body.facesCalledAny(made)).associateWith { vertex ->
            nearest(vertex) ?: vertex.also { cells.getOrPut(cellOf(it)) { ArrayList() } += it }
        }

    /** The corner [vertex] now is: the blend corner within a tolerance of it, or itself. */
    private fun corner(vertex: Vertex): Vertex = blendCorners[vertex] ?: nearest(vertex) ?: vertex

    /**
     * The body's corners that are now another: each lies within a tolerance of a blend's corner, so on a face whose box
     * holds that corner, looked up in the body's boxes of faces ([Body.facesMeeting]).
     */
    private val moved: List<Vertex> = cells.values.flatten().flatMap { at ->
        body.facesMeeting(Aabb(at.position, at.position), tolerance.linear)
    }.distinct().let(ends).filter { corner(it) !== it }

    private fun cell(value: Double): Long = kotlin.math.floor(value / tolerance.linear).toLong()

    /** The edges of the blends' faces: those that can lie along one another where blends meet across a face. */
    private val blendEdges: List<Edge> = body.facesCalledAny(made).flatMap { it.edges }.distinct()

    /** Where [edge]'s curve passes [p], within its span, or null where it does not pass it there: never searched for off its box. */
    private fun at(edge: Edge, p: Vec3): Double? {
        if (!edge.box.contains(p, tolerance.linear)) return null
        val t = edge.curve.parameter(p).let { t -> edge.curve.period?.let { wrapped(t, edge.start, it) } ?: t }
        return t.takeIf { it >= edge.start && it <= edge.end && edge.curve.point(it).distanceTo(p) <= tolerance.linear }
    }

    private val blendEdgeTree: BoxTree by lazy { BoxTree(blendEdges.map(Edge::box)) }

    // A contact can turn back along an existing rim from the corner it just reached.
    private val rims = moved.flatMap(body::edgesEnding).filter { it.curve is Line }.toSet() - blendEdges.toSet()

    private fun follows(rim: Edge, contact: Edge): Boolean {
        if (contact.curve !is Line) return false
        val from = corner(rim.startVertex)
        val to = corner(rim.endVertex)
        return listOf(corner(contact.startVertex), corner(contact.endVertex)).any { it === from || it === to }
    }

    /**
     * [edge] in pieces at each corner of another blend edge along it: where one blend's contact runs on past the
     * end of another's along the same line, as a full round's along the wall a fillet runs on beside after it, the
     * two share only that part. Each piece runs between corners as they now are.
     */
    private val pieces: Map<Edge, List<Edge>> = (blendEdges + rims).associateWith { edge ->
        val nearby = blendEdgeTree.overlapping(edge.box, tolerance.linear)
        val contacts = nearby.map(blendEdges::get).filter { other ->
            other !== edge && (edge !in rims || follows(edge, other)) && at(edge, other.midpoint) != null
        }
        val inner = contacts.flatMap { listOf(it.startVertex, it.endVertex) }.map(::corner).distinct()
            .filter { it !== corner(edge.startVertex) && it !== corner(edge.endVertex) }
            .mapNotNull { v -> at(edge, v.position)?.let { it to v } }
            .filter { (t, v) ->
                t > edge.start && t < edge.end && v.position.distanceTo(edge.startVertex.position) > tolerance.linear &&
                    v.position.distanceTo(edge.endVertex.position) > tolerance.linear
            }
            .sortedBy { it.first }
        if (inner.isEmpty()) return@associateWith listOf(edge)
        val ends = listOf(edge.start to corner(edge.startVertex)) + inner + (edge.end to corner(edge.endVertex))
        ends.zipWithNext { (a, from), (b, to) -> Edge(edge.curve, a, b, from, to) }
    }.filterValues { it.size > 1 }

    private val welded: Boolean = pieces.isNotEmpty() || moved.isNotEmpty()

    private val edges = LinkedHashMap<Edge, Coedge?>()
    private val keptByVertex = LinkedHashMap<Vertex, ArrayList<Edge>>()

    private fun recordKept(edge: Edge) {
        keptByVertex.getOrPut(edge.startVertex) { ArrayList(2) }.add(edge)
        if (edge.endVertex !== edge.startVertex) keptByVertex.getOrPut(edge.endVertex) { ArrayList(2) }.add(edge)
    }

    /** [edge] between the corners it now has, as one of the edges kept, or null where it has no length. */
    private fun keptUse(edge: Edge): Coedge? = edges.getOrPut(edge) {
        val from = corner(edge.startVertex)
        val to = corner(edge.endVertex)
        if (from === to && !edge.isClosed && edge.midpoint.distanceTo(from.position) <= tolerance.linear) return@getOrPut null
        // One edge only where each runs through the other's middle within its span: the two halves of a circle between
        // the same two corners lie on one curve and are two edges.
        val same = keptByVertex[from]?.firstOrNull { other ->
            ((other.startVertex === from && other.endVertex === to) || (other.startVertex === to && other.endVertex === from)) &&
                at(edge, other.midpoint) != null && at(other, edge.midpoint) != null
        }
        when {
            same != null -> Coedge(same, same.startVertex === from)
            from === edge.startVertex && to === edge.endVertex -> Coedge(edge, true).also { recordKept(edge) }
            else -> Edge(edge.curve, edge.start, edge.end, from, to).also(::recordKept).let { Coedge(it, true) }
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
        return (if (body.motion == null) near() else null) ?: MetAcross(body, made, tolerance).whole()
    }

    // Every face made again, its loops between the corners as they now are.
    private fun whole(): Body = Body(joined(body.faces.mapNotNull(::remade)), body.motion)

    private fun remade(face: Face): Face? {
        val loops = unpaired(face.loops.map { loop -> unspiked(loop.coedges.flatMap(::kept)) }.filter { it.isNotEmpty() })
        return loops.takeIf { it.isNotEmpty() }?.let { face.withLoops(it.map(::Loop)) }
    }

    /** [loops] without each two that run round the same edges in opposite senses, as a ring's two rims made one: they hold nothing between them. */
    private fun unpaired(loops: List<List<Coedge>>): List<List<Coedge>> {
        val left = ArrayList<List<Coedge>>()
        loops.forEach { loop -> left.firstOrNull { backOf(it, loop) }?.let(left::remove) ?: left.add(loop) }
        return left
    }

    /** Whether [b] runs round the edges of [a] the other way. */
    private fun backOf(a: List<Coedge>, b: List<Coedge>): Boolean {
        if (a.size != b.size) return false
        val back = b.asReversed()
        return a.indices.any { turn ->
            a.indices.all { i -> back[(i + turn) % a.size].let { it.edge === a[i].edge && it.forward != a[i].forward } }
        }
    }

    /**
     * The body with only the faces made again that hold an edge now in pieces or between corners now other, or a corner
     * such an edge now runs to, the rest kept as they were ([carriedBody]): any other face's edges stay its own, as no
     * edge kept or made shares both its corners. Those faces are made again in the body's order, as [whole] makes
     * every face, so each edge made is the same. Null where two blend faces to be made one cannot be.
     */
    private fun near(): Body? {
        val at = body.facesAt
        val shifted = moved.toSet()
        val changed = moved.flatMap { at[it].orEmpty() }.flatMap { it.edges }
            .filter { it.startVertex in shifted || it.endVertex in shifted } + pieces.keys
        val corners = changed.flatMap { listOf(it.startVertex, it.endVertex, corner(it.startVertex), corner(it.endVertex)) } +
            pieces.values.flatten().flatMap { listOf(it.startVertex, it.endVertex) }
        val faces = corners.distinct().flatMap { at[it].orEmpty() }.distinct().sortedWith(body.inBodyOrder)
        val remade = faces.associateWith(::remade)
        val replaced = LinkedHashMap<Face, List<Face>>()
        faces.forEach { replaced[it] = listOfNotNull(remade[it]) }
        val blends = body.facesCalledAny(made).mapNotNull { face -> if (face in remade) remade[face]?.let { face to it } else face to face }
        val group = groupsOf(blends.map { it.second })
        if (group.isEmpty()) return carriedBody(body, replaced, emptyList(), passing = true)
        val from = blends.associate { (was, now) -> now to was }
        val simplifier = Simplifier(tolerance)
        group.values.distinct().forEach { members ->
            val first = members.minBy { it.name }
            val merged = simplifier.mergedAs(members.toList(), first.name, members.flatMap { it.origins + it.name }.toSet()) ?: return null
            val was = members.map(from::getValue).sortedWith(body.inBodyOrder)
            replaced[was.first()] = listOf(merged)
            was.drop(1).forEach { replaced[it] = emptyList() }
        }
        return carriedBody(body, replaced, emptyList(), passing = true)
    }

    /** Each blend face of [blends] that shares an edge with another of one surface, with all it is to be made one with. */
    private fun groupsOf(blends: List<Face>): Map<Face, MutableSet<Face>> {
        val users = blends.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val pairs = users.values.filter {
            it.size == 2 && it[0] !== it[1] && coincident(it[0], it[1], tolerance) &&
                it[0].forward == it[1].forward
        }
        val group = LinkedHashMap<Face, MutableSet<Face>>()
        pairs.forEach { (a, b) ->
            val joint = (group[a].orEmpty() + group[b].orEmpty() + setOf(a, b)).toMutableSet()
            joint.forEach { group[it] = joint }
        }
        return group
    }

    /** [faces] with each two blend faces of one surface that share an edge made one. */
    private fun joined(faces: List<Face>): List<Face> {
        val group = groupsOf(faces.filter { it.name in made })
        if (group.isEmpty()) return faces
        val simplifier = Simplifier(tolerance)
        val done = LinkedHashSet<Face>()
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
