package dittocad.model.evaluation

import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Where an angle between two lines is measured: from [vertex], where their lines meet, null where they are parallel;
 * between [first], the first line's arm, and [second], the second's, each a unit direction from there towards the end of
 * its line farther from it, or along the line, start to end, where they are parallel. [turn] is the signed angle from
 * the first arm to the second, anticlockwise positive; [between] the angle between them, from none to a half turn.
 */
class AngleArms(val vertex: Vec2?, val first: Vec2, val second: Vec2) {
    val turn: Double = atan2(first cross second, first dot second)
    val between: Double = abs(turn)
}

/** The arms of the angle between the line from [a0] to [a1] and the line from [b0] to [b1]; null where either has no length. */
fun angleArms(a0: Vec2, a1: Vec2, b0: Vec2, b1: Vec2): AngleArms? {
    val (v, w) = (a1 - a0) to (b1 - b0)
    if (v.length == 0.0 || w.length == 0.0) return null
    val (dv, dw) = (v * (1 / v.length)) to (w * (1 / w.length))
    if (abs(dv cross dw) <= PARALLEL) return AngleArms(null, dv, dw)
    // Where the lines meet: along the first by the share its cross product with the second gives.
    val vertex = a0 + v * (((b0 - a0) cross w) / (v cross w))
    fun arm(from: Vec2, to: Vec2, direction: Vec2) = if (to.distanceTo(vertex) >= from.distanceTo(vertex)) direction else direction * -1.0
    return AngleArms(vertex, arm(a0, a1, dv), arm(b0, b1, dw))
}

/**
 * The signed turn, anticlockwise positive, from the line from [a0] to [a1] to the line from [b0] to [b1], each from its
 * start to its end, that holds their arms, as [angleArms] finds them as drawn, [angle] apart, turning the way they turn
 * as drawn.
 */
fun turnFor(a0: Vec2, a1: Vec2, b0: Vec2, b1: Vec2, angle: Double): Double {
    val arms = angleArms(a0, a1, b0, b1) ?: return angle
    // Each arm runs along its line, start to end, or against it: one against and one along is a half turn more.
    val flipped = ((arms.first dot (a1 - a0)) < 0) != ((arms.second dot (b1 - b0)) < 0)
    val way = if (arms.turn < 0) -1.0 else 1.0
    return way * angle + if (flipped) PI else 0.0
}

// Unit directions whose cross product is this small are parallel.
private const val PARALLEL = 1e-12
