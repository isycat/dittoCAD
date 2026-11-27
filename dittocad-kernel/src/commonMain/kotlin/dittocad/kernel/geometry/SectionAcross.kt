package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs

/**
 * Where [cutter] cuts a blend's [surface] across its sections, from v = [from] to v = [to]: at each v, the point of the
 * section where the cutter's signed distance is zero, by Newton's method on u from [near]. A blend ending at a face is
 * cut along this curve from its contact on one face to its contact on the other; a chamfer's sections are its
 * segments, v from 0 to 1, a fillet's its circles, v their angle. Where the face is square to the edge it is the
 * section itself. The parameter runs from 0 at [from] to 1 at [to].
 */
class SectionAcross internal constructor(
    val surface: Surface,
    val cutter: Surface,
    private val near: Double,
    private val from: Double,
    private val to: Double,
) : Curve {
    override val period: Double? get() = null

    private fun at(t: Double): Vec2 {
        val v = from + (to - from) * t
        return generateSequence(near to Double.MAX_VALUE) { (u, _) ->
            val uv = Vec2(u, v)
            val p = surface.point(uv)
            val step = cutter.signedDistance(p) / (cutter.gradient(p) dot surface.derivatives(uv).first)
            (u - step) to abs(step)
        }.drop(1).take(STEPS).firstOrNull { (u, step) -> step <= SETTLED * (1.0 + abs(u)) }?.let { Vec2(it.first, v) }
            ?: fail(FailureKind.INVALID_INPUT, "a blend does not reach the face at its end", listOf(surface.point(Vec2(near, v))))
    }

    override fun point(t: Double): Vec3 = surface.point(at(t))

    /** Across the section, less the drift along the blend that keeps the point on the cutter. */
    override fun derivative(t: Double): Vec3 {
        val uv = at(t)
        val (du, dv) = surface.derivatives(uv)
        val gradient = cutter.gradient(surface.point(uv))
        return (dv - du * ((gradient dot dv) / (gradient dot du))) * (to - from)
    }

    override fun parameter(p: Vec3): Double {
        val v = surface.parameters(p).y
        val turned = if (surface is Pipe) from + wrapped(v - from, -PI, TWO_PI) else v
        return (turned - from) / (to - from)
    }

    /** Grown by [by]; a surface's parameters may run by length, so the ends are found again on the surface grown. */
    internal fun grown(by: Similarity): SectionAcross? {
        val grownSurface = by.surface(surface) ?: return null
        val grownCutter = by.surface(cutter) ?: return null
        val (start, end) = listOf(from, to).map { grownSurface.parameters(by.point(surface.point(Vec2(near, it)))) }
        return SectionAcross(grownSurface, grownCutter, start.x, start.y, end.y)
    }

    /** Moved by [transform]; a reflection may run the surface's parameters the other way, so the ends are found again. */
    override fun transformed(transform: Transform): SectionAcross {
        val moved = surface.transformed(transform)
        if (!transform.reflects) return SectionAcross(moved, cutter.transformed(transform), near, from, to)
        val (start, end) = listOf(from, to).map { moved.parameters(transform.point(surface.point(Vec2(near, it)))) }
        return SectionAcross(moved, cutter.transformed(transform), start.x, start.y, end.y)
    }

    /** Where the tangent's share along [axis] changes sign, bracketed between evenly spread fractions across. */
    override fun extremes(axis: Vec3): List<Double> {
        val rate = OfNumber { t -> derivative(t) dot axis }
        val knots = List(EXTREME_SAMPLES + 1) { it.toDouble() / EXTREME_SAMPLES }
        return knots.zipWithNext().filter { (a, b) -> (rate(a) <= 0.0) != (rate(b) <= 0.0) }.map { (a, b) -> monotoneRoot(rate, a, b) }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is SectionAcross && surface == other.surface && cutter == other.cutter &&
                listOf(0.0, 1.0).all { other.point(other.parameter(point(it))).distanceTo(point(it)) <= tolerance.linear }
            )

    override fun toString(): String = "SectionAcross(${cutter::class.simpleName} across ${surface::class.simpleName})"

    private companion object {
        const val STEPS = 40
        const val SETTLED = 1e-12
        const val EXTREME_SAMPLES = 32
    }
}
