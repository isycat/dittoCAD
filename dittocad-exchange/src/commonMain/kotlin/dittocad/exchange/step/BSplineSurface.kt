package dittocad.exchange.step

import dittocad.kernel.math.Vec3

/**
 * A B-spline surface as a file writes it, unweighted: rows of control [points] along its first parameter, each row a
 * B-spline along its second, and the full knot vectors of both. A point is each row evaluated at the second parameter,
 * then the column those make at the first.
 */
internal class BSplineSurface(
    private val uDegree: Int,
    private val vDegree: Int,
    private val points: List<List<Vec3>>,
    private val uKnots: List<Double>,
    private val vKnots: List<Double>,
) {
    private val rows = points.map { row -> BSpline(vDegree, row, List(row.size) { 1.0 }, vKnots) }

    fun point(u: Double, v: Double): Vec3 = BSpline(uDegree, rows.map { it.point(v) }, List(rows.size) { 1.0 }, uKnots).point(u)

    /** The span of the first parameter: from the first knot a full basis covers to the last. */
    val uRange: ClosedFloatingPointRange<Double> get() = uKnots[uDegree]..uKnots[points.size]

    /** The span of the second parameter. */
    val vRange: ClosedFloatingPointRange<Double> get() = vKnots[vDegree]..vKnots[points.first().size]

    companion object {
        /** The surface of a simple B_SPLINE_SURFACE_WITH_KNOTS instance, its points scaled by [scale]. */
        fun of(entity: StepEntity, file: StepFile, scale: Double): BSplineSurface {
            val a = entity.attributes("B_SPLINE_SURFACE_WITH_KNOTS")
            val net = a[NET].items().map { row ->
                row.items().map { reference ->
                    file[reference].attributes("CARTESIAN_POINT")[1].items().map { it.number() * scale }.let { Vec3(it[0], it[1], it[2]) }
                }
            }
            val full = { times: StepValue, knots: StepValue ->
                knots.items().map { it.number() }.zip(times.items().map { it.number().toInt() }).flatMap { (knot, n) -> List(n) { knot } }
            }
            return BSplineSurface(
                a[1].number().toInt(),
                a[2].number().toInt(),
                net,
                full(a[U_TIMES], a[U_KNOTS]),
                full(a[V_TIMES], a[V_KNOTS]),
            )
        }

        /** B_SPLINE_SURFACE_WITH_KNOTS's attributes: name, the two degrees, the net, its form and three flags, then the knots. */
        private const val NET = 3
        private const val U_TIMES = 8
        private const val V_TIMES = 9
        private const val U_KNOTS = 10
        private const val V_KNOTS = 11
    }
}
