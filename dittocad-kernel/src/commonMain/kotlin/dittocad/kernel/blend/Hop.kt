package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate

/**
 * Where a fillet's ball, rolled along [edge] between [wall] and [left], would touch [left] past its border: [left] runs
 * on smoothly into [onto] across [valley], and the ball touches [onto] instead, passing over the strip of [left] between
 * the edge and the valley. It does so along the whole edge where there is no [crossing], or from where its contact
 * crosses the valley on.
 */
internal class Hop(val edge: Edge, val wall: Face, val left: Face, val onto: Face, val valley: Edge, val crossing: Crossing? = null)

/**
 * Where a hop's ball crosses the valley: at [from], the edge's parameter, it rolls onto the next face on the side [ahead]
 * says (past it where true, before it where false). [section] is the plane square to the ball's path there through its
 * [centre]; the ball touches both faces there at [foot], on the valley.
 */
internal class Crossing(val from: Double, val ahead: Boolean, val section: Plane, val foot: Vec3, val centre: Vec3)

/** The hops of the balls of [chosen] edges of this body, rolled at [size], across edges whose middles are [reached] ([Hop]). */
internal fun Body.hopsOf(chosen: List<Edge>, size: Double, reached: List<Vec3>, name: String, tolerance: Tolerance): List<Hop> {
    val uses = usesOf
    val section = Section.Round(size)
    return chosen.filter { !it.isClosed }.flatMap { edge ->
        val users = uses[edge]?.takeIf { it.size == 2 && it.count { use -> use.second.forward } == 1 } ?: return@flatMap emptyList()
        val plain by lazy { tried { RollingBall(edge, users, section, name, tolerance) } }
        users.flatMap { (left, _) ->
            val wall = users.single { it.first !== left }.first
            // A smooth edge from one of the edge's own ends is the corner's there, where the ball runs on along the next edge.
            val ends = setOf(edge.startVertex, edge.endVertex)
            left.edges.filter { valley ->
                valley !== edge && valley.startVertex !in ends && valley.endVertex !in ends &&
                    reached.any { it.distanceTo(valley.midpoint) <= tolerance.linear }
            }.mapNotNull { valley ->
                val onto = uses[valley]?.map { it.first }?.singleOrNull { it !== left }?.takeIf { it !== wall } ?: return@mapNotNull null
                if (!smoothAlong(valley, left, onto, tolerance)) return@mapNotNull null
                val moved = users.map { if (it.first === left) onto to it.second else it }
                val rolled = tried { RollingBall(edge, moved, section, name, tolerance) } ?: return@mapNotNull null
                hopOf(Hop(edge, wall, left, onto, valley), plain, rolled, size, tolerance)
            }
        }
    }
}

private const val STATIONS = 16

/** [whole] where its ball, [rolled] onto the next face, does so along the whole edge or from one crossing on; else null. */
private fun hopOf(whole: Hop, plain: RollingBall?, rolled: RollingBall, size: Double, tolerance: Tolerance): Hop? {
    val edge = whole.edge
    val at = { i: Int -> edge.curve.point(edge.start + (edge.end - edge.start) * i / STATIONS) }
    val rolls = (0..STATIONS).map { i -> rollsOnto(rolled, at(i), whole, size, tolerance) }
    val touches = (0..STATIONS).map { i -> plain?.let { ball -> touchesWithin(ball, at(i), whole.left, tolerance) } == true }
    // The ball's contact crosses the valley once: where the centre over the valley is the radius from the wall.
    val turns = (0 until STATIONS).count { rolls[it] != rolls[it + 1] }
    return when {
        // A ball that never touches the face it leaves rolls on the next face all along: its corners see to its ends.
        touches.none { it } && rolls[STATIONS / 2] -> whole
        turns != 1 -> null
        else -> crossingOf(whole, size)?.let { (foot, centre) ->
            val along = (whole.wall.normalAt(centre) cross whole.left.normalAt(foot)).normalized()
            val square = Plane(Frame.fromZ(centre, along))
            rootOn(edge, edge.start, edge.end) { square.signedDistance(it) }?.let { from ->
                Hop(edge, whole.wall, whole.left, whole.onto, whole.valley, Crossing(from, rolls.last(), square, foot, centre))
            }
        }
    }
}

/** Whether [ball], at the place on its path nearest [p], touches [left] within it. */
private fun touchesWithin(ball: RollingBall, p: Vec3, left: Face, tolerance: Tolerance): Boolean {
    val centre = ball.path.point(ball.path.parameter(p))
    return left.locate(left.surface.point(left.surface.parameters(centre)), tolerance) != Containment.OUTSIDE
}

/**
 * Whether the ball [rolled] between [hop]'s wall and the face it rolls onto, at the place on its path nearest [p],
 * touches that face within it and passes over the face it leaves: that one's surface is nearest it outside the face,
 * or no nearer than the ball reaches.
 */
private fun rollsOnto(rolled: RollingBall, p: Vec3, hop: Hop, size: Double, tolerance: Tolerance): Boolean {
    val (left, onto) = hop.left to hop.onto
    val centre = rolled.path.point(rolled.path.parameter(p))
    val onOnto = onto.surface.point(onto.surface.parameters(centre))
    val onLeft = left.surface.point(left.surface.parameters(centre))
    return onto.locate(onOnto, tolerance) != Containment.OUTSIDE &&
        (left.locate(onLeft, tolerance) == Containment.OUTSIDE || onLeft.distanceTo(centre) >= size - tolerance.linear)
}

/**
 * The point of [hop]'s valley where a ball of [size] standing on both faces there, its centre that far off them, is
 * also that far from the wall, with that centre; null where there is none within the valley.
 */
private fun crossingOf(hop: Hop, size: Double): Pair<Vec3, Vec3>? {
    val valley = hop.valley
    val centreOver = { p: Vec3 -> p + hop.left.normalAt(p) * size }
    val s = rootOn(valley, valley.start, valley.end) { p -> outward(hop.wall, centreOver(p)) - size } ?: return null
    val foot = valley.curve.point(s)
    return foot to centreOver(foot)
}

/** How far [p] lies outside [face]'s surface, along the face's outward normal. */
private fun outward(face: Face, p: Vec3): Double = face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0)

/** A parameter of [edge] between [low] and [high] where [f] of its point changes sign, by bisection of the first sign change on a sampling; null where none. */
private fun rootOn(edge: Edge, low: Double, high: Double, f: (Vec3) -> Double): Double? {
    val samples = 64
    val ts = (0..samples).map { low + (high - low) * it / samples }
    val values = ts.map { f(edge.curve.point(it)) }
    val i = (0 until samples).firstOrNull { values[it] == 0.0 || values[it] * values[it + 1] < 0.0 } ?: return null
    var (a, b) = ts[i] to ts[i + 1]
    var fa = values[i]
    repeat(BISECTIONS) {
        val m = (a + b) / 2
        val fm = f(edge.curve.point(m))
        if (fa * fm <= 0.0) {
            b = m
        } else {
            a = m
            fa = fm
        }
    }
    return (a + b) / 2
}

private const val BISECTIONS = 60
