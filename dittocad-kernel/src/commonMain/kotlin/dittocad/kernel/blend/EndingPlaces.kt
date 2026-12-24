package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex

/**
 * Whether [first] and [second] touch at [at], running on into each other without a crease, as nearly as a blend of
 * [size] on a solid of [fit] can tell: a fillet of their edge narrows to nothing there ([closedUp]).
 */
internal fun touchingAt(first: Face, second: Face, at: Vec3, size: Double, fit: Tolerance): Boolean =
    (first.normalAt(at) - second.normalAt(at)).length <= smoothWithin(size, fit)

/**
 * How far apart two unit directions may lie and be one, for a blend of [size] on a solid of [fit]: a file's faces that
 * run on into each other do so only as nearly as it fits them, which turns them by up to the fit over the blend's size.
 */
internal fun smoothWithin(size: Double, fit: Tolerance): Double = maxOf(SMOOTH, fit.linear / size)

/** Whether [at] lies on this edge's curve run on back past its end [vertex], the way the edge does not go. */
internal fun Edge.runsBackTo(vertex: Vertex, at: Vec3, tolerance: Tolerance): Boolean {
    val t = curve.parameter(at)
    val back = if (vertex === startVertex) t < start else t > end
    return back && curve.point(t).distanceTo(at) <= tolerance.linear
}

/** [edge]'s end other than [vertex]; null where both its ends are [vertex]. */
internal fun Edge.otherVertex(vertex: Vertex): Vertex? = when {
    startVertex === vertex && endVertex !== vertex -> endVertex
    endVertex === vertex && startVertex !== vertex -> startVertex
    else -> null
}

/** The way out of [edge] at its end [at]. */
internal fun outward(edge: Edge, at: Vertex): Vec3 =
    if (at === edge.endVertex) edge.curve.derivative(edge.end) else edge.curve.derivative(edge.start) * -1.0

/** The edge between faces [a] and [b] at the corner the [turns] go round. */
internal fun between(turns: List<Turn>, a: Face, b: Face): Edge =
    turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct().single { edge ->
        turns.count { (it.arriving.edge === edge || it.leaving.edge === edge) && (it.face === a || it.face === b) } == 2
    }

/**
 * The face of the blend's two that [z] runs on smoothly from at [vertex], as a wall into a corner's round: they touch and
 * do not cross, as nearly as a blend of the ending's size on a solid of [fit] can tell ([touchingAt], [runsInto]).
 */
internal fun smoothInto(z: Face, vertex: Vertex, ending: Ending, fit: Tolerance): Face? = listOf(ending.first, ending.second).firstOrNull {
    touchingAt(it, z, vertex.position, ending.size, fit) || runsInto(it, z, vertex, ending.size, fit)
}

/**
 * Whether [face] and [z] touch along the edge they share at [vertex] though they stand at an angle there: a file's edge
 * may lie on both to within [fit] and yet far to the side of the line they touch along. They touch where neither passes
 * the other by more than [fit] beside the edge ([smoothAlong]), and stand at no more of an angle than the loosest solid
 * allows a blend of [size].
 */
private fun runsInto(face: Face, z: Face, vertex: Vertex, size: Double, fit: Tolerance): Boolean {
    val loosest = fit.copy(linear = LOOSEST_FIT * FIT_MARGIN)
    if (!touchingAt(face, z, vertex.position, size, loosest)) return false
    val shared = z.edges.filter { (it.startVertex === vertex || it.endVertex === vertex) && it in face.edges }
    return shared.any { smoothAlong(it, face, z, fit) }
}
