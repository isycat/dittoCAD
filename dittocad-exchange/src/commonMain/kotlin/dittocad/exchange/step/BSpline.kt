package dittocad.exchange.step

import dittocad.kernel.math.Vec3

/** A B-spline curve as a file writes it: its [degree], control [points] and their [weights], and its full knot vector. */
internal class BSpline(val degree: Int, val points: List<Vec3>, val weights: List<Double>, val knots: List<Double>) {
    init {
        require(knots.size == points.size + degree + 1) { "a B-spline of ${points.size} points and degree $degree has ${knots.size} knots" }
    }

    /** The point at parameter [t], by de Boor's algorithm on the points lifted by their weights. */
    fun point(t: Double): Vec3 {
        val span = (degree until points.size).last { knots[it] <= t }.coerceAtMost(points.size - 1)
        val lifted = (0..degree).map { j ->
            val i = span - degree + j
            Lifted(points[i] * weights[i], weights[i])
        }.toMutableList()
        for (r in 1..degree) {
            for (j in degree downTo r) {
                val i = span - degree + j
                val denominator = knots[i + degree - r + 1] - knots[i]
                val alpha = if (denominator == 0.0) 0.0 else (t - knots[i]) / denominator
                lifted[j] =
                    Lifted(
                        lifted[j - 1].point * (1 - alpha) + lifted[j].point * alpha,
                        lifted[j - 1].weight * (1 - alpha) + lifted[j].weight * alpha,
                    )
            }
        }
        return lifted[degree].point / lifted[degree].weight
    }

    /** [count] points spread evenly over the curve's span, its ends included. */
    fun samples(count: Int): List<Vec3> {
        val (from, to) = knots[degree] to knots[points.size]
        return List(count + 1) { point(from + (to - from) * it / count) }
    }

    private class Lifted(val point: Vec3, val weight: Double)

    companion object {
        /** The B-spline of a B_SPLINE_CURVE_WITH_KNOTS instance, simple or complex with RATIONAL_B_SPLINE_CURVE's weights. */
        fun of(entity: StepEntity, file: StepFile, scale: Double): BSpline {
            val simple = entity.records.size == 1
            val curve = if (simple) entity.attributes("B_SPLINE_CURVE_WITH_KNOTS").drop(1) else entity.attributes("B_SPLINE_CURVE")
            val withKnots = entity.attributes("B_SPLINE_CURVE_WITH_KNOTS").let { if (simple) it.drop(BSPLINE_CURVE_ATTRIBUTES) else it }
            val degree = curve[0].number().toInt()
            val points = curve[1].items().map { reference ->
                file[reference].attributes("CARTESIAN_POINT")[1].items().map {
                    it.number() * scale
                }.let { Vec3(it[0], it[1], it.getOrElse(2) { 0.0 }) }
            }
            val multiplicities = withKnots[0].items().map { it.number().toInt() }
            val knots = withKnots[1].items().map { it.number() }.zip(multiplicities).flatMap { (knot, times) -> List(times) { knot } }
            val weights = if (entity.has("RATIONAL_B_SPLINE_CURVE")) {
                entity.attributes("RATIONAL_B_SPLINE_CURVE")[0].items().map { it.number() }
            } else {
                List(points.size) { 1.0 }
            }
            return BSpline(degree, points, weights, knots)
        }

        /** The attributes a simple instance repeats from B_SPLINE_CURVE after its name: degree, points, form, closed, crossing. */
        private const val BSPLINE_CURVE_ATTRIBUTES = 6
    }
}
