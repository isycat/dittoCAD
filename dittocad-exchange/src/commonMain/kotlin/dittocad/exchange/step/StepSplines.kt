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
        val simple = entity.records.size == 1
        val curve = if (simple) {
            entity.record("B_SPLINE_CURVE_WITH_KNOTS", CURVE_ATTRIBUTES).drop(1)
        } else {
            entity.record("B_SPLINE_CURVE", CURVE_ATTRIBUTES - 1)
        }
        val withKnots = entity.record("B_SPLINE_CURVE_WITH_KNOTS", if (simple) CURVE_ATTRIBUTES + KNOT_LISTS else KNOT_LISTS)
            .let { if (simple) it.drop(CURVE_ATTRIBUTES) else it }
        val degree = curve[0].number().toInt()
        val points = curve[1].items().map { point(file[it], scale) }
        val weights = entity.takeIf { it.has("RATIONAL_B_SPLINE_CURVE") }
            ?.attributes("RATIONAL_B_SPLINE_CURVE")?.get(0)?.items()?.map { it.number() }
        val knots = knots(entity, withKnots[0], withKnots[1])
        fits(entity, degree, knots, points.size, "control points")
        if (weights != null && weights.size != points.size) {
            throw StepException("#${entity.id}: ${weights.size} weights for ${points.size} control points")
        }
        return BSplineCurve(degree, knots, points, weights)
    }

    fun surface(entity: StepEntity, file: StepFile, scale: Double): BSplineSurface {
        val simple = entity.records.size == 1
        val surface = if (simple) {
            entity.record("B_SPLINE_SURFACE_WITH_KNOTS", SURFACE_ATTRIBUTES).drop(1)
        } else {
            entity.record("B_SPLINE_SURFACE", SURFACE_ATTRIBUTES - 1)
        }
        val withKnots = entity.record("B_SPLINE_SURFACE_WITH_KNOTS", if (simple) SURFACE_ATTRIBUTES + KNOTS_V + 1 else KNOTS_V + 1)
            .let { if (simple) it.drop(SURFACE_ATTRIBUTES) else it }
        val (degreeU, degreeV) = surface[0].number().toInt() to surface[1].number().toInt()
        val net = surface[2].items().map { row -> row.items().map { point(file[it], scale) } }
        val weights = if (entity.has("RATIONAL_B_SPLINE_SURFACE")) {
            entity.attributes("RATIONAL_B_SPLINE_SURFACE")[0].items().map { row -> row.items().map { it.number() } }
        } else {
            null
        }
        val knotsU = knots(entity, withKnots[0], withKnots[2])
        val knotsV = knots(entity, withKnots[1], withKnots[KNOTS_V])
        val columns = net.firstOrNull()?.size ?: 0
        val ragged = net.any { it.size != columns }
        if (ragged) {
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
        val (counts, knots) = times.items().map { it.number().toInt() } to values.items().map { it.number() }
        if (counts.size != knots.size) throw StepException("#${entity.id}: ${knots.size} knots but ${counts.size} multiplicities")
        return knots.zip(counts).flatMap { (knot, n) -> List(n) { knot } }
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

    private fun point(entity: StepEntity, scale: Double): Vec3 =
        entity.attributes("CARTESIAN_POINT")[1].items().map { it.number() * scale }.let { Vec3(it[0], it[1], it.getOrElse(2) { 0.0 }) }

    /** The attributes a simple curve repeats from B_SPLINE_CURVE after its name: degree, points, form, closed, crossing. */
    private const val CURVE_ATTRIBUTES = 6

    /** And a simple surface from B_SPLINE_SURFACE: two degrees, the net, its form, closed in u, closed in v, crossing. */
    private const val SURFACE_ATTRIBUTES = 8

    /** B_SPLINE_CURVE_WITH_KNOTS's own that are read: multiplicities, then knots. */
    private const val KNOT_LISTS = 2

    /** B_SPLINE_SURFACE_WITH_KNOTS's own: u multiplicities, v multiplicities, u knots, v knots, then the knot spec. */
    private const val KNOTS_V = 3
}
