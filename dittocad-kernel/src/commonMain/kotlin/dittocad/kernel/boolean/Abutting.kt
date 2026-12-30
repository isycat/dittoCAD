package dittocad.kernel.boolean

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.edgesMeeting
import kotlin.concurrent.Volatile

/** Work done scanning walls and edge meetings in [abutting]: counted, never timed. */
internal object Abutting {
    @Volatile
    var wallFaces = 0L
        internal set

    @Volatile
    var meetingEdges = 0L
        internal set
}

/**
 * [solids] that share no volume as the body a union of one after another, in their order, makes of them, made with no
 * Boolean: they meet only along walls, and a wall two of them share whole, corner for corner, is taken out of both, the
 * faces round it then meeting along the one's edges and merging as each union in turn merges them ([Simplifier]), under
 * the names those unions leave. Null where that is not all there is to it, for the unions to work out: a corner of one
 * solid on another's edge and not on its ends, as where a wall is shared in part; a wall more than two share; two that
 * meet along an edge only, where the faces round it lie on one surface; or a merged face a later solid leaves in pieces.
 */
internal fun abutting(solids: List<Body>, tolerance: Tolerance): Body? {
    if (solids.size < 2) return solids.singleOrNull()
    val boxes = solids.map { it.bounds }
    val tree = BoxTree(boxes)
    return if (meetLoosely(solids, boxes, tree, tolerance.linear)) null else AbuttingRun(solids, boxes, tree, tolerance).made()
}

private fun meetLoosely(solids: List<Body>, boxes: List<Aabb>, tree: BoxTree, linear: Double): Boolean = solids.indices.any { a ->
    tree.overlapping(boxes[a], linear).any { b ->
        if (b <= a) {
            false
        } else {
            AbuttingWork.pairs++
            looselyMet(solids[a], solids[b], linear) || looselyMet(solids[b], solids[a], linear)
        }
    }
}

/**
 * Whether a corner of [other] lies within [linear] of an edge of [solid] and not exactly on one of its ends: the two
 * meet there in a way that sharing whole walls does not make.
 */
private fun looselyMet(solid: Body, other: Body, linear: Double): Boolean {
    val bounds = solid.bounds
    val checked = LinkedHashSet<Vertex>()
    return other.edgesMeeting(bounds, linear).any { edge ->
        cornerOnEdge(solid, bounds, edge.startVertex, checked, linear) ||
            cornerOnEdge(solid, bounds, edge.endVertex, checked, linear)
    }
}

private fun cornerOnEdge(solid: Body, bounds: Aabb, corner: Vertex, checked: MutableSet<Vertex>, linear: Double): Boolean {
    if (!checked.add(corner)) return false
    val at = corner.position
    return bounds.contains(at, linear) && solid.edgesMeeting(Aabb(at, at), linear).any { edge ->
        AbuttingWork.edgeChecks++
        val offEnds = at != edge.startVertex.position && at != edge.endVertex.position
        offEnds && edge.bounds.contains(at, linear) && edge.distanceTo(at) <= linear
    }
}

private data class EdgeEnds(val first: Vec3, val second: Vec3)

private fun ordered(a: Vec3, b: Vec3): Boolean = when {
    a.x != b.x -> a.x < b.x
    a.y != b.y -> a.y < b.y
    else -> a.z <= b.z
}

/** The two corners [edge] runs between, in canonical order. */
private fun endsOf(edge: Edge): EdgeEnds {
    val a = edge.startVertex.position
    val b = edge.endVertex.position
    return if (ordered(a, b)) EdgeEnds(a, b) else EdgeEnds(b, a)
}

/** Whether [one] and [other] run between the same two corners along the same curve, within [linear] at [one]'s middle. */
private fun sameRun(one: Edge, other: Edge, linear: Double): Boolean =
    endsOf(one) == endsOf(other) && other.distanceTo(one.midpoint) <= linear

/** Two faces, by their places among all, that are the two sides of a wall two solids share, with each edge of the one and the other's that runs where it does. */
private class Wall(val one: Int, val other: Int, val runs: List<Pair<Edge, Edge>>)

/**
 * The unions of [solids] in turn, followed face by face: which faces each takes out, which it merges and under what
 * name, with no face cut or traced until all is known. The state is the algorithm, held for the one run.
 */
private class AbuttingRun(private val solids: List<Body>, boxes: List<Aabb>, tree: BoxTree, private val tolerance: Tolerance) {
    private val linear = tolerance.linear
    private val neighborBoxes: List<List<Aabb>> = solids.indices.map { index ->
        tree.overlapping(boxes[index], linear).filter { it != index }.map { boxes[it] }
    }
    private val faces = solids.flatMap { it.faces }
    private val solidOf = solids.flatMapIndexed { index, solid -> solid.faces.map { index } }
    private val firstOf = solids.runningFold(0) { sum, solid -> sum + solid.faces.size }
    private val indexedSolid = BooleanArray(solids.size)
    private val usersOf = LinkedHashMap<Edge, MutableList<Int>>().also { map ->
        solids.indices.forEach { index -> if (neighborBoxes[index].isNotEmpty()) indexSolidInto(index, map) }
    }
    private val shared = Shared()
    private val standing = BooleanArray(faces.size) { true }
    private val group = IntArray(faces.size) { it }
    private val names = faces.mapTo(ArrayList()) { it.name }
    private val origins = faces.mapTo(ArrayList()) { it.origins.toCollection(LinkedHashSet()) }
    private val members = faces.indices.mapTo(ArrayList()) { linkedSetOf(it) }

    private fun indexSolidInto(index: Int, map: MutableMap<Edge, MutableList<Int>>) {
        if (indexedSolid[index]) return
        indexedSolid[index] = true
        val start = firstOf[index]
        val solidFaces = solids[index].faces
        for (local in solidFaces.indices) {
            val at = start + local
            for (edge in solidFaces[local].edges) map.getOrPut(edge) { ArrayList() }.add(at)
        }
    }

    private fun rootOf(face: Int): Int = if (group[face] == face) face else rootOf(group[face]).also { group[face] = it }

    /** The faces still there that run along [edge], or along one joined with it. */
    private fun along(edge: Edge): List<Int> = shared.joinedWith(edge).flatMap { usersOf[it].orEmpty() }.filter { standing[it] }

    private fun sameSide(one: Int, other: Int, edge: Edge): Boolean = coincident(faces[one], faces[other], tolerance) &&
        (faces[one].normalAtMiddleOf(edge) dot faces[other].normalAtMiddleOf(edge)) > 0.0

    /** The walls the solids share, each face in one at most; null where a face is in more. */
    private fun walls(): List<Wall>? {
        val groups = LinkedHashMap<Set<Vec3>, MutableList<Int>>()
        solids.indices.forEach { index -> collectWallFaces(index, groups) }
        val found = groups.values.filter { it.size > 1 }.flatMap { alike ->
            alike.flatMapIndexed { at, wall ->
                alike.drop(at + 1).filter {
                    solidOf[it] != solidOf[wall]
                }.mapNotNull { other -> runs(faces[wall], faces[other])?.let { Wall(wall, other, it) } }
            }
        }
        return found.takeIf { walls -> walls.flatMap { listOf(it.one, it.other) }.let { it.size == it.toSet().size } }
    }

    private fun collectWallFaces(index: Int, groups: MutableMap<Set<Vec3>, MutableList<Int>>) {
        val near = neighborBoxes[index]
        if (near.isEmpty()) return
        val start = firstOf[index]
        solids[index].faces.forEachIndexed { local, face ->
            if (near.any { face.bounds.overlaps(it, linear) }) {
                Abutting.wallFaces++
                val corners = faceCorners(face)
                // A whole face, a ball's or a ring's, has no edge and is no wall two solids share.
                if (corners.isNotEmpty()) groups.getOrPut(corners) { ArrayList() }.add(start + local)
            }
        }
    }

    private fun faceCorners(face: Face): Set<Vec3> = LinkedHashSet<Vec3>().also { corners ->
        for (edge in face.edges) {
            corners.add(edge.startVertex.position)
            corners.add(edge.endVertex.position)
        }
    }

    /** Each edge of [wall] with the edge of [other] that runs where it does, where every one has one and the two faces face each other. */
    private fun runs(wall: Face, other: Face): List<Pair<Edge, Edge>>? {
        val facing = wall.edges.first().midpoint.let { (wall.normalAt(it) dot other.normalAt(it)) < 0.0 }
        if (!facing || wall.edges.size != other.edges.size) return null
        val otherByEnds = other.edges.groupBy(::endsOf)
        return wall.edges.mapNotNull { edge ->
            otherByEnds[endsOf(edge)]?.singleOrNull { it.distanceTo(edge.midpoint) <= linear }?.let { edge to it }
        }.takeIf { it.size == wall.edges.size }
    }

    /** The edges of different solids that run where each other do, each pair under the later of its two solids. */
    private fun meetings(): Map<Int, List<Pair<Edge, Edge>>> {
        val byEnds = LinkedHashMap<EdgeEnds, MutableList<Pair<Edge, Int>>>()
        solids.indices.forEach { index -> collectMeetingEdges(index, byEnds) }
        return byEnds.values.filter { it.size > 1 }.flatMap { alike ->
            alike.flatMapIndexed { at, (edge, solid) ->
                alike.drop(at + 1).filter { it.second != solid && sameRun(edge, it.first, linear) }.map {
                    maxOf(solid, it.second) to (edge to it.first)
                }
            }
        }.groupBy({ it.first }, { it.second })
    }

    private fun collectMeetingEdges(index: Int, byEnds: MutableMap<EdgeEnds, MutableList<Pair<Edge, Int>>>) {
        val near = neighborBoxes[index]
        if (near.isEmpty()) return
        val seen = LinkedHashSet<Edge>()
        near.forEach { box ->
            solids[index].edgesMeeting(box, linear).forEach { edge ->
                if (seen.add(edge)) {
                    Abutting.meetingEdges++
                    byEnds.getOrPut(endsOf(edge)) { ArrayList() }.add(edge to index)
                }
            }
        }
    }

    private val walled = walls()?.groupBy { maxOf(solidOf[it.one], solidOf[it.other]) }
    private val met = meetings()
    private val count = solids.size

    fun made(): Body? {
        val walls = walled ?: return null
        if ((1 until count).any { !united(it, walls[it].orEmpty()) }) return null
        val simplifier = Simplifier(tolerance)
        val merged = faces.indices.filter { group[it] == it && members[it].isNotEmpty() }.map { root ->
            simplifier.mergedAs(members[root].map { shared.rebuilt(faces[it]) }, names[root], origins[root]) ?: return null
        }
        return Body(simplifier.joinEdges(merged))
    }

    /** What the union with the solid at [turn] does, taking out [walls]; false where a union must work it out. */
    private fun united(turn: Int, walls: List<Wall>): Boolean {
        val cut = takenOut(walls)
        val apart = met[turn].orEmpty().filter { (edge, other) -> !shared.same(edge, other) }
            .flatMap { (edge, other) -> listOf(edge to along(edge), other to along(other)) }.filter { it.second.isNotEmpty() }
        val worked = cut.all { inOnePiece(members[it]) } &&
            apart.none { (edge, round) -> round.size != 2 || rootOf(round[0]) == rootOf(round[1]) || sameSide(round[0], round[1], edge) }
        if (worked) {
            val joined = walls.flatMapTo(LinkedHashSet()) { wall -> wall.runs.flatMap { it.toList() } }
            val own = (firstOf[turn] until firstOf[turn + 1]).filter { standing[it] && faces[it].edges.any(joined::contains) }
            // Solids that meet along an edge only are parted there, and only the faces on those edges are made anew ([separateAtSharedEdges]).
            val parted = apart.flatMap { it.second }
            val anew = cut.map { members[it].first() } + own + parted
            merged(anew.flatMap { members[rootOf(it)] }.distinct())
        }
        return worked
    }

    /** Takes the two faces of each of [walls] out and joins their edges; the merged faces that lose a face and keep others. */
    private fun takenOut(walls: List<Wall>): List<Int> = walls.flatMap { wall ->
        wall.runs.forEach { (edge, twin) -> shared.join(edge, twin) }
        listOf(wall.one, wall.other).map { face ->
            standing[face] = false
            rootOf(face).also { members[it] -= face }
        }
    }.distinct().filter { members[it].isNotEmpty() }

    /** Merges each of [touched], the faces a union makes anew, with the faces on its surface it meets along an edge. */
    private fun merged(touched: List<Int>) = touched.forEach { face ->
        faces[face].edges.forEach { edge ->
            val round = along(edge)
            if (round.size == 2 && rootOf(round[0]) != rootOf(round[1]) &&
                sameSide(round[0], round[1], edge)
            ) {
                merge(rootOf(round[0]), rootOf(round[1]))
            }
        }
    }

    /** Whether [pieces], faces of one merged face, still meet one another along edges, all of them. */
    private fun inOnePiece(pieces: Set<Int>): Boolean {
        val reached = linkedSetOf(pieces.first())
        val next = ArrayDeque(reached)
        while (next.isNotEmpty()) {
            faces[next.removeFirst()].edges.flatMap(::along).filter { it in pieces && reached.add(it) }.forEach(next::add)
        }
        return reached.size == pieces.size
    }

    private fun merge(one: Int, other: Int) {
        val (keep, drop) = if (members[one].size >= members[other].size) one to other else other to one
        group[drop] = keep
        members[keep] += members[drop]
        members[drop] = linkedSetOf()
        origins[keep] += origins[drop]
        origins[drop] = linkedSetOf()
        names[keep] = minOf(names[one], names[other])
    }
}

/** The edges and corners that solids sharing walls come to have in common: each stands for all it was joined with. */
private class Shared {
    private val edges = LinkedHashMap<Edge, Edge>()
    private val runs = LinkedHashMap<Edge, List<Edge>>()
    private val corners = LinkedHashMap<Vertex, Vertex>()
    private val made = LinkedHashMap<Edge, Edge>()

    private fun edgeFor(edge: Edge): Edge = edges[edge]?.takeIf { it !== edge }?.let(::edgeFor)?.also { edges[edge] = it } ?: edge

    private fun cornerFor(corner: Vertex): Vertex =
        corners[corner]?.takeIf { it !== corner }?.let(::cornerFor)?.also { corners[corner] = it } ?: corner

    fun same(edge: Edge, other: Edge): Boolean = edgeFor(edge) === edgeFor(other)

    /** [edge] and every edge joined with it. */
    fun joinedWith(edge: Edge): List<Edge> = edgeFor(edge).let { runs[it] ?: listOf(it) }

    /** [edge] and [twin], the same run in two solids, are one from here on, and so are their ends. */
    fun join(edge: Edge, twin: Edge) {
        val (kept, gone) = edgeFor(twin) to edgeFor(edge)
        if (kept !== gone) {
            runs[kept] = joinedWith(kept) + joinedWith(gone)
            edges[gone] = kept
        }
        val turned = edge.startVertex.position != twin.startVertex.position || (edge.isClosed && !alongside(edge, twin))
        val ends = if (turned) {
            listOf(edge.startVertex to twin.endVertex, edge.endVertex to twin.startVertex)
        } else {
            listOf(edge.startVertex to twin.startVertex, edge.endVertex to twin.endVertex)
        }
        ends.forEach { (one, other) ->
            val (from, to) = cornerFor(one) to cornerFor(other)
            if (from !== to) corners[from] = to
        }
    }

    private fun alongside(edge: Edge, twin: Edge) = (edge.curve.derivative(edge.start) dot twin.curve.derivative(twin.start)) > 0.0

    /** [face] round the edges and corners its own are joined into. */
    fun rebuilt(face: Face): Face {
        val loops = face.loops.map { loop -> Loop(loop.coedges.map(::standing)) }
        return if (loops == face.loops) face else Face(face.surface, face.forward, loops, face.name, face.origins)
    }

    private fun standing(use: Coedge): Coedge {
        val kept = edgeFor(use.edge)
        val whole = made.getOrPut(kept) {
            val (start, end) = cornerFor(kept.startVertex) to cornerFor(kept.endVertex)
            if (start === kept.startVertex && end === kept.endVertex) kept else Edge(kept.curve, kept.start, kept.end, start, end)
        }
        if (whole === use.edge) return use
        val turned = cornerFor(use.edge.startVertex) !== whole.startVertex || (use.edge.isClosed && !alongside(use.edge, whole))
        return Coedge(whole, use.forward != turned)
    }
}
