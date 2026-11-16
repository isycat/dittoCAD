package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * Where a chamfer of [distance] cuts [surface] beside the curve [edge]: in the edge's normal plane at each parameter,
 * the point of the surface at that distance from the edge, on the surface's side of it: along the surface's normal
 * crossed with the edge's direction, times [side]. The parameter is the edge's, so two such curves pair point for point
 * across a chamfer. Beside an edge that neither closes nor ends, as a line, it runs [within] a stretch of the edge's
 * parameter.
 */
class NormalFoot internal constructor(
    val edge: Curve,
    val surface: Surface,
    val distance: Double,
    private val side: Double,
    private val within: ClosedFloatingPointRange<Double>? = null,
) : Curve {
    override val period: Double? get() = edge.period

    /** Newton's method on the surface, the normal plane and the sphere of the distance about the edge's point. */
    override fun point(t: Double): Vec3 {
        val centre = edge.point(t)
        val tangent = edge.derivative(t).normalized()
        val start = centre + across(t) * distance
        return generateSequence(start to Double.MAX_VALUE) { (p, _) ->
            val step = solve(
                surface.gradient(p),
                tangent,
                (p - centre) * 2.0,
                Vec3(
                    surface.signedDistance(p),
                    (p - centre) dot tangent,
                    ((p - centre) dot (p - centre)) - distance * distance,
                ),
            )
            (p - step) to step.length
        }.drop(1).take(STEPS).firstOrNull { (p, length) -> length <= SETTLED * (1.0 + p.largestComponent) }?.first
            ?: fail(
                FailureKind.INVALID_INPUT,
                "a chamfer's distance does not fit on a face beside its edge",
                listOf(centre),
                remedy = "use a smaller distance",
            )
    }

    /** The direction from the edge's point at [t] into the surface, square to the edge: the side the foot lies on. */
    private fun across(t: Double): Vec3 = (surface.gradient(edge.point(t)) cross edge.derivative(t)).normalized() * side

    /** Differentiating the three conditions: the foot stays on the surface, in the turning normal plane, at the distance. */
    override fun derivative(t: Double): Vec3 {
        val p = point(t)
        val centre = edge.point(t)
        val velocity = edge.derivative(t)
        val speed = velocity.length
        val tangent = velocity / speed
        val turn = edge.curvature(t) * speed
        val rates = Vec3(0.0, -(velocity dot tangent) + ((p - centre) dot turn), -2.0 * ((p - centre) dot velocity))
        return -solve(surface.gradient(p), tangent, (p - centre) * 2.0, rates)
    }

    override fun parameter(p: Vec3): Double = edge.parameter(p)

    // A reflection turns the cross product round; the surface's normal it is taken with moves as it was.
    override fun transformed(transform: Transform) =
        NormalFoot(edge.transformed(transform), surface.transformed(transform), distance, if (transform.reflects) -side else side, within)

    /** Where the foot runs by the edge's parameter: the stretch it was given, a whole turn of a closed curve, or all of a traced one. */
    private val stretch: ClosedFloatingPointRange<Double> by lazy {
        within ?: edge.period?.let { 0.0..it } ?: when (edge) {
            is IntersectionCurve -> 0.0..edge.trace.lengths.last()
            is TouchingBranch -> 0.0..edge.span
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "chamfers along an open ${edge::class.simpleName} are not built yet",
                listOf(edge.point(0.0)),
            )
        }
    }

    /** How far the edge's parameter runs over a whole turn of a closed curve, else over the foot's stretch: what its chords are counted against. */
    internal val reach: Double get() = edge.period ?: (stretch.endInclusive - stretch.start)

    /** Where the tangent's share along [axis] changes sign, bracketed between evenly spread parameters of the edge's reach. */
    override fun extremes(axis: Vec3): List<Double> {
        val rate = { t: Double -> derivative(t) dot axis }
        val knots = List(EXTREME_SAMPLES + 1) { stretch.start + (stretch.endInclusive - stretch.start) * it / EXTREME_SAMPLES }
        return knots.zipWithNext().filter { (a, b) -> (rate(a) <= 0.0) != (rate(b) <= 0.0) }.map { (a, b) -> monotoneRoot(rate, a, b) }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is NormalFoot && edge.coincidesWith(other.edge, tolerance) && abs(distance - other.distance) <= tolerance.linear &&
                surface == other.surface
            )

    override fun toString(): String = "NormalFoot($distance from $edge on ${surface::class.simpleName})"

    private companion object {
        const val STEPS = 40
        const val SETTLED = 1e-12
        const val EXTREME_SAMPLES = 128
    }
}

/** The solution x of the 3 × 3 system whose rows are [a], [b] and [c], with right-hand side [rhs]. */
private fun solve(a: Vec3, b: Vec3, c: Vec3, rhs: Vec3): Vec3 {
    val determinant = a dot (b cross c)
    return ((b cross c) * rhs.x + (c cross a) * rhs.y + (a cross b) * rhs.z) / determinant
}

/**
 * The surface of straight segments from each point of [first] to the point of [second] at the same parameter: a chamfer
 * along a curved edge. u is the curves' parameter, v runs from 0 on [first] to 1 on [second]; the natural normal is
 * the u and v derivatives crossed.
 */
data class Ruled(val first: Curve, val second: Curve) : Surface {
    override val periodU: Double? get() = first.period

    /** The two curves at one parameter: their points, or their derivatives. */
    private class Pair2(val u: Double, val first: Vec3, val second: Vec3)

    // The last segment asked for and the last rates, one of each: a face is measured and meshed along one segment at a
    // time, and the curves, a chamfer's cuts, are found by a search each time they are asked.
    private var segment: Pair2? = null
    private var rates: Pair2? = null

    private fun segmentAt(u: Double): Pair2 =
        segment?.takeIf { it.u == u } ?: Pair2(u, first.point(u), second.point(u)).also { segment = it }

    private fun ratesAt(u: Double): Pair2 =
        rates?.takeIf { it.u == u } ?: Pair2(u, first.derivative(u), second.derivative(u)).also { rates = it }

    override fun point(uv: Vec2): Vec3 = segmentAt(uv.x).let { it.first + (it.second - it.first) * uv.y }

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> {
        val (ends, turning) = segmentAt(uv.x) to ratesAt(uv.x)
        return turning.first * (1.0 - uv.y) + turning.second * uv.y to ends.second - ends.first
    }

    override fun normal(uv: Vec2): Vec3 = derivatives(uv).let { (du, dv) -> (du cross dv).normalized() }

    /** Gauss–Newton from the segment through the first curve's nearest parameter. */
    override fun parameters(p: Vec3): Vec2 {
        val u = first.parameter(p)
        val start = Vec2(u, along(u, p))
        val refined = (0 until NEAREST_STEPS).fold(start) { uv, _ ->
            val (du, dv) = derivatives(uv)
            val miss = p - point(uv)
            val (a, b, c) = Triple(du dot du, du dot dv, dv dot dv)
            val (r, s) = (miss dot du) to (miss dot dv)
            val determinant = a * c - b * b
            Vec2(uv.x + (c * r - b * s) / determinant, uv.y + (a * s - b * r) / determinant)
        }
        return Vec2(periodU?.let { wrapped(refined.x, 0.0, it) } ?: refined.x, refined.y)
    }

    private fun along(u: Double, p: Vec3): Double {
        val (a, b) = segmentAt(u).let { it.first to it.second }
        return ((p - a) dot (b - a)) / ((b - a) dot (b - a))
    }

    override fun signedDistance(p: Vec3): Double = parameters(p).let { (p - point(it)) dot normal(it) }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
    }

    /** The segment at u = [level], measured from the first curve; the plane through it meets the surface elsewhere too, beyond its reach. */
    override fun scan(level: Double): Scan {
        val (a, b) = first.point(level) to second.point(level)
        val across = ((b - a) cross normal(Vec2(level, HALF))).normalized()
        return Scan(a, across, null, { along(level, it) }, b.distanceTo(a) * SCAN_REACH) { v -> point(Vec2(level, v)) }
    }

    override fun scanLevel(uv: Vec2): Double = uv.x

    // Under a reflection the curves swap, so the normal, their derivatives crossed, keeps to the side it was on.
    override fun transformed(transform: Transform) = if (transform.reflects) {
        Ruled(second.transformed(transform), first.transformed(transform))
    } else {
        Ruled(first.transformed(transform), second.transformed(transform))
    }

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean =
        other is Ruled && first.coincidesWith(other.first, tolerance) && second.coincidesWith(other.second, tolerance)

    private companion object {
        const val NEAREST_STEPS = 8
        const val HALF = 0.5
        const val SCAN_REACH = 2.0
    }
}

/** A chamfer face's curvature, offset and second derivatives are not built yet: they would let further blends and Booleans cross it. */
internal fun Ruled.notCrossable(): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "intersections with and blends across chamfers on curved edges are not built yet",
    listOf(first.point(0.0)),
)
