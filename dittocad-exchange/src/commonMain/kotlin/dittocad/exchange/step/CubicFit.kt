package dittocad.exchange.step

import dittocad.kernel.geometry.Curve
import dittocad.kernel.math.Vec3

/** A cubic B-spline by its control [points], [knots] and their [multiplicities], over the parameters of the curve it fits. */
class CubicFit(val points: List<Vec3>, val knots: List<Double>, val multiplicities: List<Int>)

/**
 * A cubic B-spline through [curve] from [from] to [to] within [tolerance]: Hermite pieces, each the cubic with the curve's
 * points and tangents at its ends, written as Bézier pieces joined by triple knots. A piece's error falls as the fourth
 * power of its length, so pieces are halved until a sample between every two knots lies within the tolerance; the knots
 * are the curve's own parameters.
 */
fun cubicFit(curve: Curve, from: Double, to: Double, tolerance: Double): CubicFit {
    var pieces = 1
    while (true) {
        val knots = List(pieces + 1) { from + (to - from) * it / pieces }
        val beziers = knots.zipWithNext { a, b -> hermite(curve, a, b) }
        val within = beziers.zip(knots.zipWithNext()).all { (control, span) ->
            SAMPLES.all { share ->
                bezier(control, share).distanceTo(curve.point(span.first + (span.second - span.first) * share)) <=
                    tolerance
            }
        }
        if (within || pieces >= MAX_PIECES) {
            check(within) { "a curve could not be fitted within $tolerance mm by $MAX_PIECES cubic pieces" }
            val points = beziers.flatMapIndexed { index, control -> if (index == 0) control else control.drop(1) }
            val multiplicities = listOf(DEGREE + 1) + List(pieces - 1) { DEGREE } + (DEGREE + 1)
            return CubicFit(points, knots, multiplicities)
        }
        pieces *= 2
    }
}

/** The Bézier control points of the cubic with [curve]'s points and tangents at parameters [a] and [b]. */
private fun hermite(curve: Curve, a: Double, b: Double): List<Vec3> {
    val (start, end) = curve.point(a) to curve.point(b)
    val third = (b - a) / DEGREE
    return listOf(start, start + curve.derivative(a) * third, end - curve.derivative(b) * third, end)
}

/** The point at [share] along a cubic Bézier, by de Casteljau's construction. */
internal fun bezier(control: List<Vec3>, share: Double): Vec3 {
    var level = control
    while (level.size > 1) level = level.zipWithNext { p, q -> p + (q - p) * share }
    return level.single()
}

private const val DEGREE = 3
private const val MAX_PIECES = 4096

/** Where each piece is checked: its quarters and middle, where a cubic's error peaks. */
private val SAMPLES = listOf(0.25, 0.5, 0.75)
