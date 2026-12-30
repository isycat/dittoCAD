package dittocad.exchange.step

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.clamped
import dittocad.kernel.math.Vec3

/**
 * B-spline curves and surfaces as a STEP file writes them, read as the kernel's own: exact, never refitted. A file
 * writes one simple (B_SPLINE_CURVE_WITH_KNOTS, its B_SPLINE_CURVE attributes repeated after its name) or complex, with
 * RATIONAL_B_SPLINE_CURVE's weights beside it; surfaces the same. Knots come as distinct values and how often each
 * counts; the kernel takes them written out.
 */
internal object StepSplines {
    fun curve(entity: StepEntity, file: StepFile, scale: Double): BSplineCurve {
        val simple = entity.types.size == 1
        val (curve, withKnots, rational) = if (simple) {
            val all = entity.record("B_SPLINE_CURVE_WITH_KNOTS", CURVE_ATTRIBUTES + KNOT_LISTS)
            Triple(all.subList(1, CURVE_ATTRIBUTES), all.subList(CURVE_ATTRIBUTES, all.size), null)
        } else {
            val records = entity.records
            Triple(
                records.requireRecord(entity, "B_SPLINE_CURVE", CURVE_ATTRIBUTES - 1),
                records.requireRecord(entity, "B_SPLINE_CURVE_WITH_KNOTS", KNOT_LISTS),
                records["RATIONAL_B_SPLINE_CURVE"],
            )
        }
        val degree = curve[0].number().toInt()
        val points = curve[1].items().map { point(file[it], scale) }
        val weights = rational?.get(0)?.items()?.map { it.number() }
        val knots = knots(entity, withKnots[0], withKnots[1])
        fits(entity, degree, knots, points.size, "control points")
        if (weights != null && weights.size != points.size) {
            throw StepException("#${entity.id}: ${weights.size} weights for ${points.size} control points")
        }
        return BSplineCurve(degree, knots, points, weights)
    }

    fun surface(entity: StepEntity, file: StepFile, scale: Double): BSplineSurface {
        val simple = entity.types.size == 1
        val (surface, withKnots, rational) = if (simple) {
            val all = entity.record("B_SPLINE_SURFACE_WITH_KNOTS", SURFACE_ATTRIBUTES + KNOTS_V + 1)
            Triple(all.subList(1, SURFACE_ATTRIBUTES), all.subList(SURFACE_ATTRIBUTES, all.size), null)
        } else {
            val records = entity.records
            Triple(
                records.requireRecord(entity, "B_SPLINE_SURFACE", SURFACE_ATTRIBUTES - 1),
                records.requireRecord(entity, "B_SPLINE_SURFACE_WITH_KNOTS", KNOTS_V + 1),
                records["RATIONAL_B_SPLINE_SURFACE"],
            )
        }
        val (degreeU, degreeV) = surface[0].number().toInt() to surface[1].number().toInt()
        val net = surface[2].items().map { row -> row.items().map { point(file[it], scale) } }
        val weights = rational?.get(0)?.items()?.map { row -> row.items().map { it.number() } }
        val knotsU = knots(entity, withKnots[0], withKnots[2])
        val knotsV = knots(entity, withKnots[1], withKnots[KNOTS_V])
        val columns = net.firstOrNull()?.size ?: 0
        if (net.any { it.size != columns }) {
            throw StepException("#${entity.id}: a B-spline surface's rows of control points differ in length")
        }
        fits(entity, degreeU, knotsU, net.size, "rows of control points")
        fits(entity, degreeV, knotsV, columns, "control points in a row")
        if (weights != null && (weights.size != net.size || weights.any { it.size != columns })) {
            throw StepException("#${entity.id}: a rational B-spline surface's weights are not one for each control point")
        }
        // A surface written periodic, its knots running past its domain, is clamped: its closedness is then its net's.
        return BSplineSurface(degreeU, degreeV, knotsU, knotsV, net, weights).clamped()
    }

    /** Whether [entity] is a B-spline surface STEP writes with its knots, the only kind with knots a file can hold. */
    fun isSurface(entity: StepEntity) = entity.has("B_SPLINE_SURFACE_WITH_KNOTS")

    fun isCurve(entity: StepEntity) = entity.has("B_SPLINE_CURVE_WITH_KNOTS")

    private fun knots(entity: StepEntity, times: StepValue, values: StepValue): List<Double> {
        val countValues = times.items()
        val knotValues = values.items()
        if (countValues.size != knotValues.size) {
            throw StepException("#${entity.id}: ${knotValues.size} knots but ${countValues.size} multiplicities")
        }
        val counts = IntArray(countValues.size) { countValues[it].number().toInt() }
        val total = counts.sum()
        val expanded = ArrayList<Double>(total)
        for (i in counts.indices) {
            val knot = knotValues[i].number()
            repeat(counts[i]) { expanded += knot }
        }
        return expanded
    }

    /** Whether [count] control points along a direction are what [knots] of [degree] ask for, as the kernel will take them. */
    private fun fits(entity: StepEntity, degree: Int, knots: List<Double>, count: Int, what: String) {
        if (knots.size != count + degree + 1) {
            throw StepException(
                "#${entity.id}: a B-spline of degree $degree with ${knots.size} knots needs ${knots.size - degree - 1} $what, not $count",
            )
        }
    }

    /** The attributes of [type], at least [size] of them, as a file must write them. */
    private fun StepEntity.record(type: String, size: Int): List<StepValue> = attributes(type).also {
        if (it.size < size) throw StepException("#$id: a ${type.lowercase()} with ${it.size} attributes, not $size")
    }

    private fun Map<String, List<StepValue>>.requireRecord(entity: StepEntity, type: String, size: Int): List<StepValue> {
        val found = this[type] ?: throw StepException("#${entity.id} is ${entity.type}, not $type")
        if (found.size < size) throw StepException("#${entity.id}: a ${type.lowercase()} with ${found.size} attributes, not $size")
        return found
    }

    private fun point(entity: StepEntity, scale: Double): Vec3 = entity.readTriple("CARTESIAN_POINT", scale)

    /** The attributes a simple curve repeats from B_SPLINE_CURVE after its name: degree, points, form, closed, crossing. */
    private const val CURVE_ATTRIBUTES = 6

    /** And a simple surface from B_SPLINE_SURFACE: two degrees, the net, its form, closed in u, closed in v, crossing. */
    private const val SURFACE_ATTRIBUTES = 8

    /** B_SPLINE_CURVE_WITH_KNOTS's own that are read: multiplicities, then knots. */
    private const val KNOT_LISTS = 2

    /** B_SPLINE_SURFACE_WITH_KNOTS's own: u multiplicities, v multiplicities, u knots, v knots, then the knot spec. */
    private const val KNOTS_V = 3
}
