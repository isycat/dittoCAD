package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.pointAt
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import dittocad.numbers.Message
import kotlin.math.atan2

/**
 * Where solids of a result touch along an edge, more than two faces share it. Sorting those faces around the edge pairs
 * each with the face across the material it bounds, and each pair gets its own copy of the edge, so every shell stays
 * a closed two-manifold and touching solids become separate shells.
 */
internal fun separateAtSharedEdges(faces: List<Face>): List<Face> {
    val crowded = usesOf(faces).filterValues { it.size > 2 }
    if (crowded.isEmpty()) return faces
    val replacement = crowded.flatMap { (edge, uses) ->
        pairAround(edge, uses).flatMap { pair ->
            val copy = Edge(edge.curve, edge.start, edge.end, edge.startVertex, edge.endVertex)
            pair.toList().map { use -> use to Coedge(copy, use.second.forward) }
        }
    }.toMap()
    val touched = replacement.keys.mapTo(LinkedHashSet()) { it.first }
    ManifoldWork.sharedFacesRebuilt += touched.size
    return faces.map { face ->
        if (face !in touched) {
            face
        } else {
            val loops = face.loops.map { loop -> Loop(loop.coedges.map { replacement[face to it] ?: it }) }
            face.withLoops(loops)
        }
    }
}

private fun pairAround(edge: Edge, uses: List<Pair<Face, Coedge>>): List<Pair<Pair<Face, Coedge>, Pair<Face, Coedge>>> {
    val point = edge.midpoint
    val t = edge.curve.derivative((edge.start + edge.end) / 2).normalized()
    val reference = t.anyPerpendicular()
    val across = t cross reference
    val reach = maxOf(uses.minOf { it.first.bounds.size.length } * REACH, MIN_REACH)
    class Around(val use: Pair<Face, Coedge>, val angle: Double, val opens: Boolean)
    val sorted = uses.map { use ->
        val (face, coedge) = use
        val normal = face.normalAt(point)
        val travel = if (coedge.forward) t else -t
        val into = normal cross travel
        val sample = face.surface.point(face.surface.parameters(point + into * reach)) - point
        val flat = sample - t * (sample dot t)
        Around(use, atan2(flat dot across, flat dot reference), (normal dot (t cross into)) < 0.0)
    }.sortedBy { it.angle }
    val start = sorted.indexOfFirst { it.opens }
    if (start < 0 || sorted.size % 2 != 0) nonManifold(edge, uses)
    return (0 until sorted.size / 2).map { pair ->
        val opener = sorted[(start + 2 * pair) % sorted.size]
        val closer = sorted[(start + 2 * pair + 1) % sorted.size]
        if (!opener.opens || closer.opens) nonManifold(edge, uses)
        opener.use to closer.use
    }
}

/**
 * How far into each face, as a share of the smallest face's size, the faces are sampled to order them around the edge:
 * far enough that faces tangent along the edge already part by their curvature, near enough that no other edge
 * intervenes.
 */
private const val REACH = 1e-3

/** The least sampling distance, in millimetres, well above the rounding noise of model coordinates. */
private const val MIN_REACH = 1e-5

private fun nonManifold(edge: Edge, uses: List<Pair<Face, Coedge>>): Nothing = fail(
    FailureKind.NON_MANIFOLD_RESULT,
    Message.say(
        "the ${uses.size} face sides meeting at the edge from {} to {} do not pair into closed shells",
        pointAt(edge.startVertex.position),
        pointAt(edge.endVertex.position),
    ),
    at = listOf(edge.midpoint),
    faces = uses.map { it.first.name }.distinct(),
)

/** Gives each shell its own vertices where shells only touch, so no vertex belongs to two shells. */
internal fun separateShellVertices(body: Body): Body {
    val shells = body.shells
    if (shells.size < 2) return body
    val owner = LinkedHashMap<Vertex, Int>()
    var anyShared = false
    val shared = ArrayList<LinkedHashMap<Vertex, Vertex>>(shells.size)
    for (index in shells.indices) {
        val renamed = LinkedHashMap<Vertex, Vertex>()
        for (face in shells[index]) {
            for (edge in face.edges) {
                recordShellVertex(owner, renamed, edge.startVertex, index)
                recordShellVertex(owner, renamed, edge.endVertex, index)
            }
        }
        if (renamed.isNotEmpty()) anyShared = true
        shared += renamed
    }
    if (!anyShared) return if (inShellOrder(body.faces, shells)) body else Body(shells.flatten())
    return Body(shells.flatMapIndexed { index, shell -> if (shared[index].isEmpty()) shell else rebuilt(shell, shared[index]) })
}

private fun inShellOrder(faces: List<Face>, shells: List<List<Face>>): Boolean {
    var index = 0
    for (shell in shells) {
        for (face in shell) {
            if (faces[index++] !== face) return false
        }
    }
    return index == faces.size
}

private fun recordShellVertex(owner: MutableMap<Vertex, Int>, renamed: MutableMap<Vertex, Vertex>, vertex: Vertex, shell: Int) {
    val first = owner.getOrPut(vertex) { shell }
    if (first != shell) renamed.getOrPut(vertex) { Vertex(vertex.position) }
}

/**
 * [body] with each vertex where its faces meet in more than one fan given a vertex of its own for each fan: a fan is
 * the edges at the vertex joined where one follows another round a face's loop. A rod through a cylinder of twice its
 * radius, along the inside of its wall, leaves two openings in the wall that touch at one point, the wall's material
 * meeting there from above and from below; one vertex for both fans made a shell whose Euler characteristic is odd (a
 * NIST test part cut by itself moved, report 405). A fan is told by the ends of the edges at the vertex, so the two
 * ends of an edge that closes there may lie in different fans.
 */
internal fun separatePinchedVertices(body: Body): Body =
    separatePinchedVertices(body.faces) { true }.let { faces -> if (faces === body.faces) body else Body(faces) }

/**
 * [separatePinchedVertices] of [faces], some of a solid's, at the vertices [at] allows alone: those where they hold
 * every face that meets there. These very faces where no such vertex is pinched.
 */
internal fun separatePinchedVertices(faces: List<Face>, at: (Vertex) -> Boolean): List<Face> {
    val byVertex = cornersAt(faces, at)
    val renamed = LinkedHashMap<EdgeEnd, Vertex>()
    byVertex.forEach { (vertex, here) ->
        fans(here).drop(1).forEach { fan ->
            val own = Vertex(vertex.position)
            fan.forEach { renamed[it] = own }
        }
    }
    if (renamed.isEmpty()) return faces
    val moved = faces.flatMap(Face::edges).distinct().associateWith { edge ->
        val (start, end) = renamed[EdgeEnd(edge, true)] to renamed[EdgeEnd(edge, false)]
        if (start == null && end == null) edge else Edge(edge.curve, edge.start, edge.end, start ?: edge.startVertex, end ?: edge.endVertex)
    }
    return faces.map { face ->
        if (face.edges.none { moved.getValue(it) !== it }) return@map face
        Face(
            face.surface,
            face.forward,
            face.loops.map { loop ->
                Loop(loop.coedges.map { Coedge(moved.getValue(it.edge), it.forward) })
            },
            face.name,
            face.origins,
        )
    }
}

private fun cornersAt(faces: List<Face>, at: (Vertex) -> Boolean): Map<Vertex, MutableList<Pair<Coedge, Coedge>>> {
    val byVertex = LinkedHashMap<Vertex, MutableList<Pair<Coedge, Coedge>>>()
    val rejected = LinkedHashSet<Vertex>()
    for (face in faces) {
        for (loop in face.loops) collectLoopCorners(loop.coedges, at, byVertex, rejected)
    }
    return byVertex
}

private fun collectLoopCorners(
    coedges: List<Coedge>,
    at: (Vertex) -> Boolean,
    byVertex: MutableMap<Vertex, MutableList<Pair<Coedge, Coedge>>>,
    rejected: MutableSet<Vertex>,
) {
    for (i in coedges.indices) {
        val into = coedges[i]
        val vertex = into.endVertex
        val list = byVertex[vertex] ?: if (vertex in rejected) {
            null
        } else if (at(vertex)) {
            ArrayList<Pair<Coedge, Coedge>>().also { byVertex[vertex] = it }
        } else {
            rejected += vertex
            null
        }
        if (list != null) {
            ManifoldWork.pinchedCorners++
            list += into to coedges[(i + 1) % coedges.size]
        }
    }
}

/**
 * [body] with each of the [loosened] vertices set amid the ends of the edges that meet at it, and how far each then
 * lies from them. A cut's curve passes a crossing on a file's loose edge as far off as the edge lies off its faces, and
 * further where the cut meets a face at a shallow angle: the vertex stood on the edge, the whole of that gap from the
 * curve's end. Amid the ends it lies half as far from each, as a file's tolerant vertex does, and the solid a cut makes
 * is no looser than it need be. A vertex that lies no nearer its edges' ends so is left where it is. The vertices
 * [looser] than the solids cut are set so too, though the tolerance, raised to a file's accuracy, holds them.
 */
internal fun settled(
    body: Body,
    loosened: Map<Vertex, Double>,
    looser: Set<Vertex>,
    corners: CornerCuts? = null,
): Pair<Body, Map<Vertex, Double>> = settled(body.faces, body.edges, loosened, looser, corners).let { (faces, loose) ->
    (if (faces === body.faces) body else Body(faces)) to loose
}

/** [settled] of [faces], some of a solid's that hold every face at each of the vertices [loosened] or [looser], and their [edges]. */
internal fun settled(
    faces: List<Face>,
    edges: List<Edge>,
    loosened: Map<Vertex, Double>,
    looser: Set<Vertex>,
    corners: CornerCuts? = null,
): Pair<List<Face>, Map<Vertex, Double>> {
    val asked = loosened.keys + looser
    if (asked.isEmpty()) return faces to loosened
    val ends = LinkedHashMap<Vertex, MutableList<Pair<Edge, Double>>>()
    for (edge in edges) {
        if (edge.startVertex in asked) ends.getOrPut(edge.startVertex) { ArrayList() } += edge to edge.start
        if (edge.endVertex in asked) ends.getOrPut(edge.endVertex) { ArrayList() } += edge to edge.end
    }
    val stops = ends.mapNotNull { (v, at) -> circleStop(at)?.let { (rim, t) -> (rim to v) to t } }.toMap()
    val moved = ends.mapNotNull { (vertex, at) ->
        val points = at.map { (edge, t) -> edge.curve.point(stops[edge to vertex] ?: t) }
        val amid = amid(points)
        val (was, now) = points.maxOf(vertex.position::distanceTo) to points.maxOf(amid::distanceTo)
        (vertex to (Vertex(amid) to now)).takeIf { now < was }
    }.toMap()
    if (moved.isEmpty()) return faces to loosened
    val stillLoose = moved.filterKeys { it in loosened }.values
    val renamed = moved.mapValues { it.value.first }
    corners?.renamed(renamed)
    return rebuilt(faces, renamed, stops) to (loosened - moved.keys + stillLoose)
}

/** The middle of the smallest ball that holds [points], as nearly as [BALL_STEPS] steps towards the farthest of them bring it. */
private fun amid(points: List<Vec3>): Vec3 =
    (1..BALL_STEPS).fold(points.first()) { centre, step -> centre + (points.maxBy(centre::distanceTo) - centre) / (step + 1.0) }

/** Steps towards the farthest point: the middle found lies within a hundredth of the ball's radius of the true one. */
private const val BALL_STEPS = 10_000

/** An end of an edge: the edge, and whether it is the edge's start. */
private data class EdgeEnd(val edge: Edge, val start: Boolean)

/** The ends of edges at one vertex in the fans [corners] join them in, each corner joining an edge's end to the next's start. */
private fun fans(corners: List<Pair<Coedge, Coedge>>): List<List<EdgeEnd>> {
    val endOf = { use: Coedge, last: Boolean -> EdgeEnd(use.edge, use.forward != last) }
    val parent = LinkedHashMap<EdgeEnd, EdgeEnd>()
    var components = 0
    fun root(end: EdgeEnd): EdgeEnd {
        val current = parent[end]
        if (current == null) {
            parent[end] = end
            components++
            return end
        }
        return if (current == end) end else root(current).also { parent[end] = it }
    }
    corners.forEach { (into, out) ->
        val (a, b) = root(endOf(into, true)) to root(endOf(out, false))
        if (a != b) {
            parent[b] = a
            components--
        }
    }
    return if (components <= 1) emptyList() else parent.keys.groupBy(::root).values.toList()
}

private fun rebuilt(shell: List<Face>, renamed: Map<Vertex, Vertex>, stops: Map<Pair<Edge, Vertex>, Double> = emptyMap()): List<Face> {
    val moved = shell.flatMap(Face::edges).distinct().associateWith { edge ->
        val start = renamed[edge.startVertex] ?: edge.startVertex
        val end = renamed[edge.endVertex] ?: edge.endVertex
        if (start === edge.startVertex && end === edge.endVertex) return@associateWith edge
        val from = stops[edge to edge.startVertex]?.takeIf { start !== edge.startVertex } ?: edge.start
        val to = stops[edge to edge.endVertex]?.takeIf { end !== edge.endVertex } ?: edge.end
        Edge(edge.curve, from, to, start, end)
    }
    return shell.map { face ->
        if (face.edges.none { moved.getValue(it) !== it }) return@map face
        val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(moved.getValue(it.edge), it.forward) }) }
        face.withLoops(loops)
    }
}

/**
 * This solid with each edge more than two of its faces share, as a file writes the pieces of a part that touch only
 * along a line, made one edge for each two faces that close a shell there ([separateAtSharedEdges]): each face then
 * meets one other across each of its edges, and moves as any face does. This very solid where no edge is so shared,
 * or where its faces do not pair round it.
 */
fun Body.withSharedEdgesSeparated(): Body {
    val separated = outcomeOf { separateAtSharedEdges(faces) }.orNull() ?: return this
    return if (separated === faces) this else Body(separated, motion)
}
