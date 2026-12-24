package dittocad.kernel.blend

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The parts of the concave edges' rounds round a [ChainStep]'s [ring] where every one is held by the convex edges: a
 * concave edge's ball passes through one convex edge until it comes to that edge's end, and through the next from
 * there, so its round is one part for each convex edge it is held by. A part ends where the ball comes to its concave
 * edge's end, to its convex edge's end, or to both in one place.
 */
internal class HeldParts(
    private val ring: ChainStep.Ring,
    private val between: Face,
    private val radius: Double,
    private val tolerance: Tolerance,
) {
    /**
     * The place of [path] nearest where the ball beside [at], a place on the step's face, is centred: off that face into
     * the open, as a path about an edge comes past the same place under the face too.
     */
    private fun beside(path: Curve, at: Vec3): Double = path.parameter(at + between.normalAt(at) * radius)

    /** A part its ball is centred in from the one of [ends] to the other, and whether it ends at its concave edge's end ([root]) and at its convex edge's ([rim]). */
    private class Reach(val ends: List<Vec3>, val root: Boolean, val rim: Boolean, val length: Double)

    /**
     * Where [fill]'s ball, on the face beyond concave edge [root], touches that face at its [end] or else its start. A
     * ball held by a convex edge rises and falls as the step narrows and widens, so the section through the concave
     * edge's end is not the one nearest that end: it is the one whose centre lies level with the face's end, in the
     * plane of that end's edge and the face's normal there.
     */
    private fun atSeam(fill: ChangingStep.Fill, root: Int, end: Boolean): Double? {
        val use = ring.roots[root]
        val seam = ring.innerSeams[if (end) root else (root + ring.roots.size - 1) % ring.roots.size] ?: return null
        val wall = ring.inners[root].surface
        val across = { s: Double ->
            val p = fill.path.point(s)
            val t = seam.curve.parameter(p)
            val on = seam.curve.point(t)
            (p - on) to (wall.normal(wall.parameters(on)) cross seam.curve.derivative(t)).normalized()
        }
        val near = beside(fill.path, (if (end) use.endVertex else use.startVertex).position)
        return newton(near, {
            across(it).let { (off, square) -> off dot square }
        }, { fill.path.derivative(it) dot across(it).second }, tolerance)
    }

    /** Where on [path] the ball passes through [at], a place of a convex edge; null where none does. */
    private fun heldAt(path: Curve, at: Vec3): Double? = beside(path, at).let { seed ->
        newton(seed, { (path.point(it) - at) dot path.derivative(it).normalized() }, { path.derivative(it).length }, tolerance)
    }?.takeIf { abs(path.point(it).distanceTo(at) - radius) <= tolerance.linear }

    /** Whether a ball centred [centre] passes through convex edge [hold] between that edge's ends, not through it run on past one. */
    private fun within(hold: Int, centre: Vec3): Boolean {
        val rim = ring.rims[hold]
        if (rim.edge.isClosed) return true
        return listOf(rim.startVertex to 1.0, rim.endVertex to -1.0).all { (end, inward) ->
            val runs = rim.edge.curve.derivative(rim.edge.parameterOf(end.position)).normalized() * (if (rim.forward) 1.0 else -1.0)
            ((centre - end.position) dot runs) * inward >= -tolerance.linear
        }
    }

    /**
     * The part of concave edge [root]'s round held by convex edge [hold], from where its ball is beside [start]: that
     * concave edge's start ([whole]) or that convex edge's; null where there is none.
     */
    private fun reach(root: Int, hold: Int, start: Vec3, whole: Boolean): Reach? {
        val fill = ring.held(root, hold, start)
        val from = fill?.let { if (whole) atSeam(it, root, false) else heldAt(it.path, start) }
        return if (fill == null || from == null || !within(hold, fill.path.point(from))) null else onward(fill, root, hold, from)
    }

    /** The part of concave edge [root]'s round, [fill] held by convex edge [hold], from its ball at [from] on to the first of those edges' ends. */
    private fun onward(fill: ChangingStep.Fill, root: Int, hold: Int, from: Double): Reach? {
        val path = fill.path
        // How far on from there a place of the path lies, the way the ring runs, a path that closes counted from there.
        val use = ring.roots[root]
        val runs = use.edge.curve.derivative(use.edge.parameterOf(path.point(from))) * (if (use.forward) 1.0 else -1.0)
        val rate = path.derivative(from).let { it.length * (if ((it dot runs) > 0.0) 1.0 else -1.0) }
        val ahead = { s: Double -> (s - from) * rate }
        val near = { s: Double -> path.period?.let { wrapped(s, from - it / 2, it) } ?: s }
        val rootEnd = atSeam(fill, root, true)?.takeIf { within(hold, path.point(it)) }?.let(near)
        val rimEnd = ring.rims[hold].takeIf { !it.edge.isClosed }?.let { heldAt(path, it.endVertex.position) }?.let(near)
        val ends = listOf(rootEnd, rimEnd).map { end -> end?.takeIf { ahead(it) > tolerance.linear } }
        return ends.filterNotNull().minByOrNull(ahead)?.let { to ->
            val (atRoot, atRim) = ends.map { it != null && abs(it - to) * path.derivative(to).length <= tolerance.linear }
            Reach(listOf(from, to).map(path::point), atRoot, atRim, ahead(to))
        }
    }

    /** The parts in the order the ring runs through them; null where the balls do not roll all round it. */
    fun found(): List<ChainStep.Part>? {
        val start = ring.roots[0].startVertex.position
        // Where two convex edges meet beside concave edge 0's start, the one the ball is held by from there on.
        var hold = ring.rims.indices.maxByOrNull { reach(0, it, start, true)?.length ?: -1.0 } ?: return null
        val first = hold
        var root = 0
        var at = start
        var whole = true
        val parts = mutableListOf<ChainStep.Part>()
        // Each part ends at an edge's end.
        val most = ring.roots.size + ring.rims.size
        do {
            val reach = reach(root, hold, at, whole) ?: return null
            parts += ChainStep.Part(root, hold, reach.ends)
            at = (if (reach.root) ring.roots[root] else ring.rims[hold]).endVertex.position
            whole = reach.root
            if (reach.root) root = (root + 1) % ring.roots.size
            if (reach.rim) hold = (hold + 1) % ring.rims.size
            // Back at concave edge 0's start, held as there.
            val round = whole && root == 0 && hold == first
        } while (!round && parts.size <= most)
        return parts.takeIf { it.size <= most }
    }
}
