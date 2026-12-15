package dittocad.kernel.blend

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * [edges] with every edge each runs on into smoothly, and those edges' own, until the chain ends at a corner, closes,
 * or splits: a blend picked on one edge of a rounded outline follows the outline. At a vertex an edge runs on into
 * the one edge there whose direction continues its own and whose two faces continue its two without a crease, each
 * the same face or one tangent to it there; where none does, or more than one, the chain stops there.
 * The edges keep the order they were given in, the ones added after them; only edges [joins] accepts are added.
 */
internal fun tangentChains(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean = { true }): List<Edge> {
    if (edges.isEmpty()) return edges
    val links = Links(body)
    val chained = LinkedHashSet(edges)
    val waiting = ArrayDeque(edges.filterNot(Edge::isClosed))
    while (waiting.isNotEmpty()) {
        val edge = waiting.removeFirst()
        listOf(edge.startVertex, edge.endVertex).mapNotNull { links.next(edge, it) }.filter { joins(it) && chained.add(it) }
            .forEach(waiting::add)
    }
    return chained.toList()
}

/** The edges and faces of [body] round each vertex and edge, to find what an edge runs on into. */
private class Links(body: Body) {
    private val facesOf = LinkedHashMap<Edge, MutableList<Face>>().apply {
        body.faces.forEach { face -> face.edges.forEach { getOrPut(it, ::ArrayList) += face } }
    }
    private val atVertex = LinkedHashMap<Vertex, MutableList<Edge>>().apply {
        body.edges.forEach { edge ->
            getOrPut(edge.startVertex, ::ArrayList) += edge
            if (!edge.isClosed) getOrPut(edge.endVertex, ::ArrayList) += edge
        }
    }

    /** The one edge [edge] runs on into at [vertex], its faces going on too; null where none does, or more than one. */
    fun next(edge: Edge, vertex: Vertex): Edge? {
        val out = leaving(edge, vertex)
        val sides = facesOf[edge].orEmpty()
        return atVertex[vertex].orEmpty().filter {
            it !== edge && !it.isClosed && runsOn(out, leaving(it, vertex)) && continues(sides, facesOf[it].orEmpty(), vertex)
        }.singleOrNull()
    }
}

/** Whether an edge leaving a vertex [out] runs on into one leaving it [other]: they leave it in opposite directions. */
private fun runsOn(out: Vec3, other: Vec3): Boolean = (out dot other) < 0.0 && (out cross other).length <= SMOOTH

/** Whether the faces beside one edge, [sides], go on as [next]'s at [vertex]: two each, paired off the same or tangent there. */
private fun continues(sides: List<Face>, next: List<Face>, vertex: Vertex): Boolean {
    if (sides.size != 2 || next.size != 2) return false
    val alike = { a: Face, b: Face -> a === b || (a.normalAt(vertex.position) - b.normalAt(vertex.position)).length <= SMOOTH }
    return (alike(sides[0], next[0]) && alike(sides[1], next[1])) || (alike(sides[0], next[1]) && alike(sides[1], next[0]))
}

/** The unit direction [edge] leaves [vertex] in, along the edge. */
private fun leaving(edge: Edge, vertex: Vertex): Vec3 =
    if (vertex === edge.startVertex) edge.curve.derivative(edge.start).normalized() else -edge.curve.derivative(edge.end).normalized()

/** The sine of the angle under which two edges, or two faces, run on into each other smoothly at a vertex. */
internal const val SMOOTH = 1e-6
