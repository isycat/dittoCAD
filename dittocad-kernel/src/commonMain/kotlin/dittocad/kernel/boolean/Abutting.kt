package dittocad.kernel.boolean

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * [solids] that share no volume as the body a union of one after another, in their order, makes of them, made with no
 * Boolean: they meet only along walls, and a wall two of them share whole, corner for corner, is taken out of both, the
 * faces round it then meeting along the one's edges and merging as each union in turn merges them ([Simplifier]), under
 * the names those unions leave. Null where that is not all there is to it, for the unions to work out: a corner of one
 * solid on another's edge and not on its ends, as where a wall is shared in part; a wall more than two share; two that
 * meet along an edge only, where the faces round it lie on one surface; or a merged face a later solid leaves in pieces.
 */
internal fun abutting(solids: List<Body>, tolerance: Tolerance): Body? = when {
    solids.size < 2 -> solids.singleOrNull()
    meetLoosely(solids, tolerance.linear) -> null
    else -> Abutting(solids, tolerance).made()
}

private fun meetLoosely(solids: List<Body>, linear: Double): Boolean = solids.indices.any { a ->
    (a + 1 until solids.size).any { b ->
        solids[a].bounds.overlaps(solids[b].bounds, linear) &&
            (looselyMet(solids[a], solids[b], linear) || looselyMet(solids[b], solids[a], linear))
    }
}

/**
 * Whether a corner of [other] lies within [linear] of an edge of [solid] and not exactly on one of its ends: the two
 * meet there in a way that sharing whole walls does not make.
 */
private fun looselyMet(solid: Body, other: Body, linear: Double): Boolean = other.vertices.any { corner ->
    val at = corner.position
    solid.edges.any { edge ->
        at != edge.startVertex.position && at != edge.endVertex.position && edge.bounds.contains(at, linear) &&
            edge.distanceTo(at) <= linear
    }
}

/** The two corners [edge] runs between, as places. */
private fun endsOf(edge: Edge): Set<Vec3> = setOf(edge.startVertex.position, edge.endVertex.position)

/** Whether [one] and [other] run between the same two corners along the same curve, within [linear] at [one]'s middle. */
private fun sameRun(one: Edge, other: Edge, linear: Double): Boolean =
    endsOf(one) == endsOf(other) && other.distanceTo(one.midpoint) <= linear

/** Two faces, by their places among all, that are the two sides of a wall two solids share, with each edge of the one and the other's that runs where it does. */
private class Wall(val one: Int, val other: Int, val runs: List<Pair<Edge, Edge>>)

/**
 * The unions of [solids] in turn, followed face by face: which faces each takes out, which it merges and under what
 * name, with no face cut or traced until all is known. The state is the algorithm, held for the one run.
 */
private class Abutting(solids: List<Body>, private val tolerance: Tolerance) {
    private val linear = tolerance.linear
    private val faces = solids.flatMap { it.faces }
    private val solidOf = solids.flatMapIndexed { index, solid -> solid.faces.map { index } }
    private val firstOf = solids.runningFold(0) { sum, solid -> sum + solid.faces.size }
    private val usersOf: Map<Edge, List<Int>> = faces.flatMapIndexed { at, face ->
        face.edges.map { it to at }
    }.groupBy({ it.first }, { it.second })
    private val shared = Shared()
    private val standing = BooleanArray(faces.size) { true }
    private val group = IntArray(faces.size) { it }
    private val names = faces.mapTo(ArrayList()) { it.name }
    private val origins = faces.mapTo(ArrayList()) { it.origins }
    private val members = faces.indices.mapTo(ArrayList()) { mutableListOf(it) }

    private fun rootOf(face: Int): Int = if (group[face] == face) face else rootOf(group[face]).also { group[face] = it }

    /** The faces still there that run along [edge], or along one joined with it. */
    private fun along(edge: Edge): List<Int> = shared.joinedWith(edge).flatMap { usersOf[it].orEmpty() }.filter { standing[it] }

    private fun sameSide(one: Int, other: Int, edge: Edge): Boolean = coincident(faces[one], faces[other], tolerance) &&
        (faces[one].normalAtMiddleOf(edge) dot faces[other].normalAtMiddleOf(edge)) > 0.0

    /** The walls the solids share, each face in one at most; null where a face is in more. */
    private fun walls(): List<Wall>? {
        val found = faces.indices.groupBy { at ->
            faces[at].edges.flatMapTo(LinkedHashSet(), ::endsOf)
            // A whole face, a ball's or a ring's, has no edge and is no wall two solids share.
        }.filterKeys { it.isNotEmpty() }.values.filter { it.size > 1 }.flatMap { alike ->
            alike.flatMapIndexed { at, wall ->
                alike.drop(at + 1).filter {
                    solidOf[it] != solidOf[wall]
                }.mapNotNull { other -> runs(faces[wall], faces[other])?.let { Wall(wall, other, it) } }
            }
        }
        return found.takeIf { walls -> walls.flatMap { listOf(it.one, it.other) }.let { it.size == it.toSet().size } }
    }

    /** Each edge of [wall] with the edge of [other] that runs where it does, where every one has one and the two faces face each other. */
    private fun runs(wall: Face, other: Face): List<Pair<Edge, Edge>>? {
        val facing = wall.edges.first().midpoint.let { (wall.normalAt(it) dot other.normalAt(it)) < 0.0 }
        if (!facing || wall.edges.size != other.edges.size) return null
        return wall.edges.mapNotNull { edge -> other.edges.singleOrNull { sameRun(edge, it, linear) }?.let { edge to it } }.takeIf {
            it.size ==
                wall.edges.size
        }
    }

    /** The edges of different solids that run where each other do, each pair under the later of its two solids. */
    private fun meetings(solids: List<Body>): Map<Int, List<Pair<Edge, Edge>>> =
        solids.flatMapIndexed { index, solid -> solid.edges.map { it to index } }.groupBy { endsOf(it.first) }.values.filter { it.size > 1 }
            .flatMap { alike ->
                alike.flatMapIndexed { at, (edge, solid) ->
                    alike.drop(at + 1).filter { it.second != solid && sameRun(edge, it.first, linear) }.map {
                        maxOf(solid, it.second) to
                            (edge to it.first)
                    }
                }
            }.groupBy({ it.first }, { it.second })

    private val walled = walls()?.groupBy { maxOf(solidOf[it.one], solidOf[it.other]) }
    private val met = meetings(solids)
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
            // Solids that meet along an edge only are parted there, and every face of the result is made anew ([separateAtSharedEdges]).
            val anew = if (apart.isEmpty()) cut.map { members[it].first() } + own else (0 until firstOf[turn + 1]).filter { standing[it] }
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
    private fun inOnePiece(pieces: List<Int>): Boolean {
        val reached = linkedSetOf(pieces.first())
        val next = ArrayDeque(reached)
        val own = pieces.toCollection(LinkedHashSet())
        while (next.isNotEmpty()) {
            faces[next.removeFirst()].edges.flatMap(::along).filter { it in own && reached.add(it) }.forEach(next::add)
        }
        return reached.size == pieces.size
    }

    private fun merge(one: Int, other: Int) {
        group[other] = one
        members[one] += members[other]
        members[other] = mutableListOf()
        origins[one] = origins[one] + origins[other]
        names[one] = minOf(names[one], names[other])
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
