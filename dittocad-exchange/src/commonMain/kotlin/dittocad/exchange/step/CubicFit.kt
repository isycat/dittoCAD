package dittocad.exchange.step

import dittocad.kernel.geometry.Curve
import dittocad.kernel.math.Vec3
import dittocad.numbers.Notation

/** A cubic B-spline by its control [points], [knots] and their [multiplicities], over the parameters of the curve it fits. */
class CubicFit(val points: List<Vec3>, val knots: List<Double>, val multiplicities: List<Int>)

/**
 * A cubic B-spline through [curve] from [from] to [to] within [tolerance]: adaptive Hermite pieces, each the cubic with
 * the curve's points and tangents at its ends, written as Bézier pieces joined by triple knots. Only spans whose samples
 * stray past [tolerance] are halved, so knots gather where the curve bends sharply and stay sparse elsewhere; the knots
 * are the curve's own parameters.
 */
fun cubicFit(curve: Curve, from: Double, to: Double, tolerance: Double): CubicFit =
    checkNotNull(cubicFitOrNull(curve, from, to, tolerance)) {
        "a curve could not be fitted within ${Notation.DEFAULT.length(tolerance)} by $MAX_PIECES cubic pieces"
    }

/** [cubicFit], or null where the curve cannot be followed within [tolerance]. */
internal fun cubicFitOrNull(curve: Curve, from: Double, to: Double, tolerance: Double): CubicFit? {
    val pieces = ArrayList<Pair<Double, List<Vec3>>>()

    fun fitSpan(a: Double, b: Double): Boolean {
        val control = hermite(curve, a, b)
        val targets = SAMPLES.map { share -> curve.point(a + (b - a) * share) }
        val within = SAMPLES.indices.all { i -> bezier(control, SAMPLES[i]).distanceTo(targets[i]) <= tolerance }
        if (within) {
            pieces += b to control
            return true
        }
        val mid = (a + b) * 0.5
        val linear = chord(control.first(), control.last())
        val chordFits = SAMPLES.indices.all { i -> bezier(linear, SAMPLES[i]).distanceTo(targets[i]) <= tolerance }
        if (chordFits || mid == a || mid == b) {
            pieces += b to linear
            return chordFits
        }
        return pieces.size + 1 < MAX_PIECES && fitSpan(a, mid) && fitSpan(mid, b)
    }
    if (!fitSpan(from, to)) return null
    val knots = listOf(from) + pieces.map { it.first }
    val points = pieces.flatMapIndexed { index, (_, control) -> if (index == 0) control else control.drop(1) }
    val multiplicities = listOf(DEGREE + 1) + List(pieces.size - 1) { DEGREE } + (DEGREE + 1)
    return CubicFit(points, knots, multiplicities)
}

/** A cubic Bézier straight from [start] to [end], used where a tiny span crosses a sharp tangent jump. */
private fun chord(start: Vec3, end: Vec3): List<Vec3> {
    val step = (end - start) / DEGREE.toDouble()
    return listOf(start, start + step, end - step, end)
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
