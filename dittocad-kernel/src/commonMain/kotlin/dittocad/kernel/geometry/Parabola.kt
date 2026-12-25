package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * The parabola through [start] and [end] that runs there towards [control]: (1 − t)² start + 2t(1 − t) control + t² end,
 * from t = 0 at [start] to 1 at [end], running on beyond both. It lies in the plane of its three points and joins two
 * straight lines through [control] smoothly.
 */
data class Parabola(val start: Vec3, val control: Vec3, val end: Vec3) : Curve {
    override val period: Double? get() = null

    /** The velocity at t = 0. */
    private val leg = (control - start) * 2.0

    /** The constant acceleration. */
    val bend: Vec3 = (start - control * 2.0 + end) * 2.0

    override fun point(t: Double): Vec3 = start + leg * t + bend * (t * t / 2.0)

    override fun derivative(t: Double): Vec3 = leg + bend * t

    /** The real root of the cubic (B(t) − p)·B′(t) = 0 nearest [p]. */
    override fun parameter(p: Vec3): Double {
        val offset = start - p
        val cubic = bend dot bend / 2.0
        val square = 1.5 * (leg dot bend)
        val linear = (offset dot bend) + (leg dot leg)
        val constant = offset dot leg
        val roots = if (abs(cubic) <=
            DEGENERATE * (leg dot leg)
        ) {
            listOf(-constant / linear)
        } else {
            cubicRoots(square / cubic, linear / cubic, constant / cubic)
        }
        return roots.minBy { point(it).distanceTo(p) }
    }

    override fun transformed(transform: Transform) = Parabola(transform.point(start), transform.point(control), transform.point(end))

    /** Where the velocity is square to [axis]: the velocity is linear in t, so at one parameter at most. */
    override fun extremes(axis: Vec3): List<Double> {
        val rate = bend dot axis
        return if (rate == 0.0) emptyList() else listOf(-(leg dot axis) / rate)
    }

    /**
     * The least and the greatest parameter at which the parabola lies in [box], as far as [margin] out of it: null where
     * it passes it by. Along each axis its coordinate is a quadratic in t, so it enters and leaves each slab of the box
     * at the roots of two quadratics; between consecutive ones it lies in the box all along or nowhere, as its middle
     * does: the roots themselves lie on the box's sides, in or out of it by how they round.
     */
    fun spanWithin(box: Aabb, margin: Double): Pair<Double, Double>? {
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        val breaks = axes.flatMap { axis ->
            listOf((box.min dot axis) - margin, (box.max dot axis) + margin).flatMap { bound ->
                quadraticRoots((bend dot axis) / 2.0, leg dot axis, (start dot axis) - bound)
            }
        }.distinct().sorted()
        val held = breaks.zipWithNext().filter { (a, b) -> box.contains(point((a + b) / 2.0), margin) }.flatMap { it.toList() }
        return if (held.isEmpty()) null else held.min() to held.max()
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Parabola &&
        control.distanceTo(other.control) <= tolerance.linear &&
        (
            (start.distanceTo(other.start) <= tolerance.linear && end.distanceTo(other.end) <= tolerance.linear) ||
                (start.distanceTo(other.end) <= tolerance.linear && end.distanceTo(other.start) <= tolerance.linear)
            )

    /** The parabola bends most at its vertex, where its speed is least. */
    internal val curvatureBound: Double get() = curvatureOver(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)

    /** The most it bends over the parameters from [from] to [to]: where its speed is least, nearest its vertex. */
    internal fun curvatureOver(from: Double, to: Double): Double {
        if (bend.length == 0.0) return 0.0
        val slowest = (-(leg dot bend) / (bend dot bend)).coerceIn(minOf(from, to), maxOf(from, to))
        val least = derivative(slowest).length
        return (leg cross bend).length / (least * least * least)
    }

    /** The most it bends where it lies within [within] of [p], along each axis; not at all where it passes by. */
    internal fun curvatureNear(p: Vec3, within: Double): Double =
        spanWithin(Aabb(p, p), within)?.let { (from, to) -> curvatureOver(from, to) } ?: 0.0

    private companion object {
        const val DEGENERATE = 1e-24
    }
}

/** The real roots of t³ + a t² + b t + c, by the trigonometric method where there are three and Cardano's where there is one. */
internal fun cubicRoots(a: Double, b: Double, c: Double): List<Double> {
    val shift = a / 3.0
    val p = b - a * a / 3.0
    val q = 2.0 * a * a * a / 27.0 - a * b / 3.0 + c
    val discriminant = q * q / 4.0 + p * p * p / 27.0
    return if (p == 0.0) {
        listOf(cbrt(-q) - shift)
    } else if (discriminant > 0.0) {
        val root = sqrt(discriminant)
        listOf(cbrt(-q / 2.0 + root) + cbrt(-q / 2.0 - root) - shift)
    } else {
        val radius = 2.0 * sqrt(-p / 3.0)
        val angle = acos((3.0 * q / (p * radius)).coerceIn(-1.0, 1.0)) / 3.0
        List(ROOTS) { radius * cos(angle - 2.0 * PI * it / ROOTS) - shift }
    }
}

/** A cubic has three roots where its discriminant allows. */
private const val ROOTS = 3
