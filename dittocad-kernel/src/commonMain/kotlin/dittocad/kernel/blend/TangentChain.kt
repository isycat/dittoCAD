package dittocad.kernel.blend

import dittocad.kernel.boolean.oneSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.edgesAround
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * [edges] with every edge each runs on into smoothly, and those edges' own, until the chain ends at a corner, closes,
 * or splits: a blend picked on one edge of a rounded outline follows the outline. At a vertex an edge runs on into
 * the one edge there whose direction continues its own and whose two faces continue its two without a crease, each
 * the same face or one tangent to it there; where none does, or more than one, the chain stops there.
 * The edges keep the order they were given in, the ones added after them; only edges [joins] accepts are added.
 */
internal fun tangentChains(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean = { true }): List<Edge> =
    tangentChains(body, edges, joins, SMOOTH)

/**
 * [tangentChains], and on past an open end across joints smooth only as nearly as the file fits its edges
 * ([smoothWithin]), as nearly as it tells the longer of the two. Such a longer run is taken only where both its ends lie
 * clear of a notch: in the inner corner of one a blend of it cannot end, and the run then stays at the loose joint.
 */
internal fun looseChains(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean): List<Edge> {
    val chained = tangentChains(body, edges, joins, picking = true) { _, _ -> SMOOTH }
    val within = { fit: Double ->
        { one: Edge, next: Edge -> maxOf(SMOOTH, fit / maxOf(one.bounds.size.length, next.bounds.size.length)) }
    }
    // What the file's edges keep to is read over the whole body, and only where a run would go on at the loosest it may be.
    if (tangentChains(body, chained, joins, true, within(LOOSEST_FIT * FIT_MARGIN)).size == chained.size) return chained
    val loose = tangentChains(body, chained, joins, true, within(Tolerance.DEFAULT.over(body).linear))
    return if (loose.size == chained.size || body.endsInNotch(loose.toSet())) chained else loose
}

/** Whether an open end of the run [chained] lies in the inner corner of a notch. */
private fun Body.endsInNotch(chained: Set<Edge>): Boolean = chained.filterNot(Edge::isClosed).any { edge ->
    listOf(edge.startVertex, edge.endVertex).any { end ->
        edgesEnding(end).none { it !== edge && it in chained } && endsInNotch(edge, end)
    }
}

/**
 * Whether [edge] ends at [end] in the inner corner of a notch: of the other edges there one turns the way [edge] does,
 * the notch's far side, and one the other way, the notch's own. At the foot of a wall both turn the other way.
 */
private fun Body.endsInNotch(edge: Edge, end: Vertex): Boolean {
    val convex = turnsOut(edge) ?: return false
    val turns = edgesEnding(end).filter { it !== edge }.map { turnsOut(it) }
    return convex in turns && !convex in turns
}

/** Whether the solid turns outwards over [edge], at its middle; null where its two faces run on into each other there. */
internal fun Body.turnsOut(edge: Edge): Boolean? {
    val (one, other) = facesOn(edge).takeIf { it.size == 2 } ?: return null
    val at = edge.midpoint
    val use = coedgeOf(one, edge)
    val along = edge.curve.derivative((edge.start + edge.end) / 2).normalized() * (if (use.forward) 1.0 else -1.0)
    val turn = (one.normalAt(at) cross other.normalAt(at)) dot along
    return if (abs(turn) <= SMOOTH) null else turn > 0.0
}

private fun coedgeOf(face: Face, edge: Edge): Coedge {
    for (loop in face.loops) {
        for (coedge in loop.coedges) {
            if (coedge.edge === edge) return coedge
        }
    }
    error("edge not found in face")
}

internal fun tangentChains(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean, smooth: Double): List<Edge> =
    tangentChains(body, edges, joins) { _, _ -> smooth }

/** The same, two edges running on into each other as nearly as [smooth] has it for them. */
private fun tangentChains(
    body: Body,
    edges: List<Edge>,
    joins: (Edge) -> Boolean,
    picking: Boolean = false,
    smooth: (Edge, Edge) -> Double,
): List<Edge> {
    if (edges.isEmpty()) return edges
    val chained = LinkedHashSet(edges)
    val waiting = ArrayDeque(edges.filterNot(Edge::isClosed))
    while (waiting.isNotEmpty()) {
        val edge = waiting.removeFirst()
        body.continuation(edge, edge.startVertex, picking, smooth)?.let { if (joins(it) && chained.add(it)) waiting.add(it) }
        body.continuation(edge, edge.endVertex, picking, smooth)?.let { if (joins(it) && chained.add(it)) waiting.add(it) }
    }
    return chained.toList()
}

/** The one edge [edge] runs on into smoothly at [vertex], as [tangentChains] says; a branch has none, whichever of its edges is asked for. */
internal fun Body.continuation(edge: Edge, vertex: Vertex, smooth: Double): Edge? = continuation(edge, vertex) { _, _ -> smooth }

private fun Body.continuation(edge: Edge, vertex: Vertex, picking: Boolean = false, smooth: (Edge, Edge) -> Double): Edge? {
    val out = leaving(edge, vertex)
    val sides = facesOn(edge)
    return edgesAround(vertex).singleOrNull {
        if (it === edge || it.isClosed) return@singleOrNull false
        val on = leaving(it, vertex)
        if ((out dot on) >= 0.0) return@singleOrNull false
        val next = facesOn(it)
        val limit = smooth(edge, it)
        ((out cross on).length <= limit && continues(sides, next, vertex, limit)) ||
            splitAt(edge, it, vertex) || (picking && splitSurface(sides, next, vertex))
    }
}

// Where two surfaces cross, their intersection fixes the tangent even if a file fits the two curves separately.
private fun splitSurface(sides: List<Face>, next: List<Face>, vertex: Vertex): Boolean {
    if (sides.size != 2 || next.size != 2) return false
    val shared = sides.singleOrNull { it in next } ?: return false
    val before = sides.first { it !== shared }
    val after = next.first { it !== shared }
    return before.forward == after.forward && oneSurface(before.surface, after.surface) &&
        (shared.normalAt(vertex.position) cross before.normalAt(vertex.position)).length > SMOOTH
}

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
