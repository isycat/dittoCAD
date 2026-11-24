package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Where a chamfer of [distance] cuts [surface] beside the curve [edge]: in the edge's normal plane at each parameter,
 * the point of the surface at that distance from the edge, on the surface's side of it: along the surface's normal
 * crossed with the edge's direction, times [side]. The parameter is the edge's, so two such curves pair point for point
 * across a chamfer. Beside an edge that neither closes nor ends, as a line, or beside part of one that closes, it
 * runs [within] a stretch of the edge's parameter. Each point is moved [lift] along the surface's normal there: a cut lifted off its face, as the side of
 * a cutter that carries a chamfer past its faces stands on it.
 */
class NormalFoot internal constructor(
    val edge: Curve,
    val surface: Surface,
    val distance: Double,
    private val side: Double,
    private val within: ClosedFloatingPointRange<Double>? = null,
    val lift: Double = 0.0,
) : Curve {
    override val period: Double? get() = edge.period

    /** This cut moved [by] further along the surface's normal. */
    internal fun lifted(by: Double) = NormalFoot(edge, surface, distance, side, within, lift + by)

    override fun point(t: Double): Vec3 = foot(t).let { if (lift == 0.0) it else it + surface.gradient(it) * lift }

    /** Newton's method on the surface, the normal plane and the sphere of the distance about the edge's point. */
    private fun foot(t: Double): Vec3 {
        val centre = edge.point(t)
        val tangent = edge.derivative(t).takeIf { it.length > 0.0 }?.normalized()
            ?: fail(FailureKind.INVALID_INPUT, "a chamfer's edge has no direction at a point", listOf(centre))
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
    private fun across(t: Double): Vec3 {
        val square = surface.gradient(edge.point(t)) cross edge.derivative(t)
        if (square.length == 0.0) {
            fail(FailureKind.INVALID_INPUT, "a chamfer's edge runs along the normal of a face beside it", listOf(edge.point(t)))
        }
        return square.normalized() * side
    }

    /** Differentiating the three conditions: the foot stays on the surface, in the turning normal plane, at the distance. */
    override fun derivative(t: Double): Vec3 {
        val p = foot(t)
        val centre = edge.point(t)
        val velocity = edge.derivative(t)
        val speed = velocity.length
        val tangent = velocity / speed
        val turn = edge.curvature(t) * speed
        val rates = Vec3(0.0, -(velocity dot tangent) + ((p - centre) dot turn), -2.0 * ((p - centre) dot velocity))
        val moving = -solve(surface.gradient(p), tangent, (p - centre) * 2.0, rates)
        return if (lift == 0.0) moving else moving + surface.hessian(p) * moving * lift
    }

    /**
     * The parameter of the edge's point in whose normal plane [p] lies. A B-spline edge's own nearest point stops at its
     * ends, where a cut running on past them does not: there the normal plane is found by Newton's method from it.
     */
    override fun parameter(p: Vec3): Double = if (lift == 0.0) square(p) else nearestLifted(p)

    /** The parameter of the edge's point in whose normal plane [p] lies. */
    private fun square(p: Vec3): Double {
        val start = edge.parameter(p)
        val spline = edge as? BSplineCurve ?: return start
        return (0 until STEPS).fold(start) { t, _ ->
            val (offset, tangent) = (p - spline.point(t)) to spline.derivative(t)
            val rate = (offset dot spline.secondDerivative(t)) - (tangent dot tangent)
            if (rate == 0.0) t else t - (offset dot tangent) / rate
        }
    }

    /**
     * The parameter of the lifted cut's point nearest [p], by Newton's method from the edge's normal plane through it on
     * the offset's share along the tangent, its rate measured across a small change of parameter, kept where the foot
     * runs: a lifted point need not lie in its edge's normal plane.
     */
    private fun nearestLifted(p: Vec3): Double {
        val off = { t: Double -> (p - point(t)) dot derivative(t).normalized() }
        var t = held(square(p))
        for (step in 0 until STEPS) {
            val value = off(t)
            if (abs(value) <= SETTLED * (1.0 + p.largestComponent)) break
            val across = RATE_STEP * (1.0 + abs(t))
            val rate = (off(t + across) - off(t - across)) / (2 * across)
            if (rate == 0.0) break
            t = held(t - value / rate)
        }
        return t
    }

    /** Grown by [by], running by its edge's parameter as that grows, the stretch it was given with it. */
    internal fun grown(by: Similarity): GrownCurve? {
        val grownEdge = by.curve(edge) ?: return null
        val grownSurface = by.surface(surface) ?: return null
        val stretch = within?.let { it.start * grownEdge.rate..it.endInclusive * grownEdge.rate }
        return GrownCurve(NormalFoot(grownEdge.curve, grownSurface, by.length(distance), side, stretch, by.length(lift)), grownEdge.rate)
    }

    // A reflection turns the cross product round; the surface's normal it is taken with moves as it was.
    override fun transformed(transform: Transform) = NormalFoot(
        edge.transformed(transform),
        surface.transformed(transform),
        distance,
        if (transform.reflects) -side else side,
        within,
        lift,
    )

    /** Where the foot runs by the edge's parameter: the stretch it was given, a whole turn of a closed curve, or all of a traced one. */
    private val stretch: ClosedFloatingPointRange<Double> by lazy {
        within ?: edge.period?.let { 0.0..it } ?: when (edge) {
            is IntersectionCurve -> 0.0..edge.trace.lengths.last()
            is TouchingBranch -> 0.0..edge.span
            is BSplineCurve -> edge.knots.first()..edge.knots.last()
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "chamfers along an open ${edge::class.simpleName} are not built yet",
                listOf(edge.point(0.0)),
            )
        }
    }

    /**
     * Where the foot runs, a quarter of its stretch on past either end: on an edge that does not close, or over the
     * stretch it was given of one that does, as a chamfer carried past a seam onto a face that lies beside only part of
     * the edge's turn; null over a whole turn.
     */
    internal val open: ClosedFloatingPointRange<Double>? by lazy {
        stretch.takeIf { edge.period == null || within != null }?.let {
            ((it.endInclusive - it.start) * OPEN_REACH).let { past -> it.start - past..it.endInclusive + past }
        }
    }

    /** [u] held where the foot runs, brought first round the turn of a closed edge to the side of it nearer that stretch. */
    internal fun held(u: Double): Double = open?.let { range ->
        val near = edge.period?.let { wrapped(u, (range.start + range.endInclusive) / 2 - it / 2, it) } ?: u
        near.coerceIn(range)
    } ?: u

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
                abs(lift - other.lift) <= tolerance.linear &&
                surface == other.surface
            )

    override fun toString(): String =
        "NormalFoot($distance from $edge on ${surface::class.simpleName}${if (lift == 0.0) "" else ", lifted $lift"})"

    private companion object {
        const val STEPS = 40
        const val SETTLED = 1e-12
        const val EXTREME_SAMPLES = 128
        const val OPEN_REACH = 0.25
        const val RATE_STEP = 1e-7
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

    /**
     * The derivatives crossed. Where the ruling has no length, as where a chamfer runs out to nothing at a point, the
     * ruling's way is that of the rulings beside it, on the side they have a length: the surface there is their limit.
     */
    override fun normal(uv: Vec2): Vec3 = derivatives(uv).let { (du, dv) ->
        if (dv.length > NO_RULING * (1.0 + du.length)) return (du cross dv).normalized()
        // The rulings grow from nothing as fast as the curves part, which may be slowly: steps out double until one has a length.
        val beside = generateSequence(ACCELERATION_STEP * (1.0 + abs(uv.x))) { it * 2 }.take(SEARCH_DOUBLINGS).map { step ->
            listOf(uv.x - step, uv.x + step).map { u -> first.point(u).let { second.point(u) - it } }.maxBy { it.length }
        }.firstOrNull { it.length > NO_RULING * (1.0 + du.length) } ?: dv
        (du cross beside).normalized()
    }

    // The last point whose parameters were found, with them: a trace asks a point's distance and then its normal.
    private var located: Pair<Vec3, Vec2>? = null

    override fun parameters(p: Vec3): Vec2 = located?.takeIf { it.first == p }?.second ?: nearest(p).also { located = p to it }

    /** Gauss–Newton from the segment through the first curve's nearest parameter. */
    private fun nearest(p: Vec3): Vec2 {
        val u = held(first.parameter(p))
        val start = Vec2(u, along(u, p))
        val refined = (0 until NEAREST_STEPS).fold(start) { uv, _ ->
            val (du, dv) = derivatives(uv)
            val miss = p - point(uv)
            val (a, b, c) = Triple(du dot du, du dot dv, dv dot dv)
            val (r, s) = (miss dot du) to (miss dot dv)
            val determinant = a * c - b * b
            if (determinant <= 0.0) uv else Vec2(held(uv.x + (c * r - b * s) / determinant), across(uv.y + (a * s - b * r) / determinant))
        }
        return Vec2(periodU?.let { wrapped(refined.x, 0.0, it) } ?: refined.x, refined.y)
    }

    /** [v] held within a segment's length of the segment: further out the rulings may cross, where the surface has no normal. */
    private fun across(v: Double): Double = v.coerceIn(-ACROSS_REACH, 1.0 + ACROSS_REACH)

    /** [u] held within where the first curve runs, where it is a chamfer's cut along an edge that does not close. */
    private fun held(u: Double): Double = (first as? NormalFoot)?.held(u) ?: u

    private fun along(u: Double, p: Vec3): Double {
        val (a, b) = segmentAt(u).let { it.first to it.second }
        // A ruling of no length, where a chamfer runs out to nothing, is all one point: any way across it is that point.
        val square = (b - a) dot (b - a)
        return if (square == 0.0) 0.0 else ((p - a) dot (b - a)) / square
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

    /**
     * The point at [uv], its derivatives and its second derivatives. Along a ruling it does not bend; across, each curve's
     * acceleration is measured from its derivatives a small step either side, as a chamfer's cut, found by a search, has
     * no closed form for it.
     */
    private fun curved(uv: Vec2): BSplineSurface.Curved {
        val (du, dv) = derivatives(uv)
        val step = ACCELERATION_STEP * (1.0 + abs(uv.x))
        val acceleration = { curve: Curve -> (curve.derivative(uv.x + step) - curve.derivative(uv.x - step)) / (2.0 * step) }
        val turning = ratesAt(uv.x)
        return BSplineSurface.Curved(
            point(uv),
            du,
            dv,
            acceleration(first) * (1.0 - uv.y) + acceleration(second) * uv.y,
            turning.second - turning.first,
            Vec3.ZERO,
        )
    }

    /** How the normal turns at [uv] along each derivative (Weingarten), and the metric it is read in. */
    private fun turnAt(at: BSplineSurface.Curved): Pair<Matrix2, Matrix2> {
        val normal = (at.du cross at.dv).normalized()
        val metric = Matrix2(at.du dot at.du, at.du dot at.dv, at.du dot at.dv, at.dv dot at.dv)
        val second = Matrix2(at.duu dot normal, at.duv dot normal, at.duv dot normal, at.dvv dot normal)
        return metric to metric.inverse() * second * -1.0
    }

    /** The larger of the two principal curvatures at [uv], whichever way each bends. */
    private fun curvature(uv: Vec2): Double = turnAt(curved(uv)).second.let { turn ->
        val mean = (turn.a + turn.d) / 2.0
        abs(mean) + sqrt(maxOf(0.0, mean * mean - turn.determinant))
    }

    /**
     * A bound taken for the principal curvatures within [reach] of [p]: the most at a grid of points about its nearest,
     * as far each way as [reach] takes the derivatives there, and half as much again; without bound where some of that
     * grid lies past where the cuts reach. Measured, not proven, as a B-spline's bends are ([SurfaceBends]).
     */
    internal fun bendBound(p: Vec3, reach: Double): Double {
        val uv = parameters(p)
        val (du, dv) = derivatives(uv)
        val (spanU, spanV) = reach / du.length to reach / dv.length
        val steps = -BOUND_STEPS..BOUND_STEPS
        val most = steps.maxOf { i ->
            steps.maxOf { j ->
                // Where a cut does not reach so far past its edge's end, the surface is not there to bound.
                outcomeOf { curvature(Vec2(held(uv.x + spanU * i / BOUND_STEPS), across(uv.y + spanV * j / BOUND_STEPS))) }.orNull()
                    ?: Double.POSITIVE_INFINITY
            }
        }
        return most * BEND_MARGIN
    }

    /** The second derivatives of the signed distance at [p]: the shape operator of the surface moved out to [p], read at its nearest point. */
    internal fun distanceHessian(p: Vec3): Matrix3 {
        val at = curved(parameters(p))
        val normal = (at.du cross at.dv).normalized()
        val (metric, turn) = turnAt(at)
        val distance = (p - at.point) dot normal
        val seen = turn * (Matrix2.IDENTITY + turn * distance).inverse() * metric.inverse()
        val sides = listOf(at.du, at.dv)
        return listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1).fold(Matrix3.ZERO) { sum, (i, j) ->
            sum +
                Matrix3.outer(sides[i], sides[j]) * seen[i, j]
        }
    }

    private companion object {
        /** How short a ruling, against the surface's rate along it, has no way of its own. */
        const val NO_RULING = 1e-12
        const val SEARCH_DOUBLINGS = 40

        const val NEAREST_STEPS = 8
        const val HALF = 0.5
        const val SCAN_REACH = 2.0
        const val ACCELERATION_STEP = 1e-5
        const val BOUND_STEPS = 2
        const val ACROSS_REACH = 1.0
        const val BEND_MARGIN = 1.5
    }
}

/** A chamfer face's offset is not built yet: it would let a ball roll along it. */
internal fun Ruled.notCrossable(): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "blends rolling across chamfers on curved edges are not built yet",
    listOf(first.point(0.0)),
)
