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
internal fun tangentChains(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean = { true }): List<Edge> =
    tangentChains(body, edges, joins, SMOOTH)

internal fun tangentChains(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean, smooth: Double): List<Edge> {
    if (edges.isEmpty()) return edges
    val chained = LinkedHashSet(edges)
    val waiting = ArrayDeque(edges.filterNot(Edge::isClosed))
    while (waiting.isNotEmpty()) {
        val edge = waiting.removeFirst()
        listOf(edge.startVertex, edge.endVertex).mapNotNull { body.continuation(edge, it, smooth) }
            .filter { joins(it) && chained.add(it) }
            .forEach(waiting::add)
    }
    return chained.toList()
}

/** The one edge [edge] runs on into smoothly at [vertex], as [tangentChains] says; a branch has none, whichever of its edges is asked for. */
internal fun Body.continuation(edge: Edge, vertex: Vertex, smooth: Double): Edge? {
    val out = leaving(edge, vertex)
    val sides = facesOn(edge)
    return edgesEnding(vertex).filter {
        val on = leaving(it, vertex)
        val smoothly = runsOn(out, on, smooth) && continues(sides, facesOn(it), vertex, smooth)
        it !== edge && !it.isClosed && (smoothly || ((out dot on) < 0.0 && splitAt(edge, it, vertex)))
    }.singleOrNull()
}

/** Whether an edge leaving a vertex [out] runs on into one leaving it [other]: they leave it in opposite directions. */
private fun runsOn(out: Vec3, other: Vec3, smooth: Double): Boolean = (out dot other) < 0.0 && (out cross other).length <= smooth

/** Whether the faces beside one edge, [sides], go on as [next]'s at [vertex]: two each, paired off the same or tangent there. */
private fun continues(sides: List<Face>, next: List<Face>, vertex: Vertex, smooth: Double): Boolean {
    if (sides.size != 2 || next.size != 2) return false
    val alike = { a: Face, b: Face -> a === b || (a.normalAt(vertex.position) - b.normalAt(vertex.position)).length <= smooth }
    return (alike(sides[0], next[0]) && alike(sides[1], next[1])) || (alike(sides[0], next[1]) && alike(sides[1], next[0]))
}

/** The unit direction [edge] leaves [vertex] in, along the edge. */
private fun leaving(edge: Edge, vertex: Vertex): Vec3 =
    if (vertex === edge.startVertex) edge.curve.derivative(edge.start).normalized() else -edge.curve.derivative(edge.end).normalized()

/** The sine of the angle under which two edges, or two faces, run on into each other smoothly at a vertex. */
internal const val SMOOTH = 1e-6
