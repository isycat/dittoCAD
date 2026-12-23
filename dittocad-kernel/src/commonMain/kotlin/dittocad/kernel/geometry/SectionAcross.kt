package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs

/**
 * Where [cutter] cuts a blend's [surface] across its sections, from v = [from] to v = [to]: at each v, the point of the
 * section where the cutter's signed distance is zero, by Newton's method on u, at [from] from [near], at [to] from [nearTo]
 * and between them from the straight way between the two, so that a cutter curved enough to cross a section twice, as a round's
 * torus, is met on the side both ends lie on. A blend ending at a face is cut along this curve from its contact on one
 * face to its contact on the other; a chamfer's sections are its segments, v from 0 to 1, a fillet's its circles, v
 * their angle. Where the face is square to the edge it is the section itself. The parameter runs from 0 at [from] to 1 at [to].
 */
class SectionAcross internal constructor(
    val surface: Surface,
    val cutter: Surface,
    private val near: Double,
    private val from: Double,
    private val to: Double,
    private val nearTo: Double = near,
) : Curve {
    override val period: Double? get() = null

    private val spline = ((surface as? Ruled)?.first as? NormalFoot)?.takeIf { it.edge is BSplineCurve }

    /** Where the cutter crosses the section at [from] and the one at [to]; null where it misses it. */
    private val low: Double? by lazy { crossing(from, near) }
    private val high: Double? by lazy { crossing(to, nearTo) }

    private fun at(t: Double): Vec2 {
        val v = from + (to - from) * t
        val seed = low?.let { start -> high?.let { end -> start + (end - start) * t } } ?: (near + (nearTo - near) * t)
        // A section the cutter misses is searched to the end of every step out: not again at an end already known missed.
        val missed = (t == 0.0 && low == null) || (t == 1.0 && high == null)
        return (if (missed) null else crossing(v, seed))?.let { Vec2(it, v) }
            ?: fail(FailureKind.INVALID_INPUT, "a blend does not reach the face at its end", listOf(surface.point(Vec2(seed, v))))
    }

    private fun crossing(v: Double, seed: Double): Double? = outcomeOf { newton(v, seed) }.orNull() ?: bracketed(v, seed)

    /** Newton's method on u from [seed]; null where it does not settle, or a step runs off without end. */
    private fun newton(v: Double, seed: Double): Double? = generateSequence(seed to Double.MAX_VALUE) { (u, _) ->
        val uv = Vec2(u, v)
        val p = surface.point(uv)
        val step = cutter.signedDistance(p) / (cutter.gradient(p) dot surface.derivatives(uv).first)
        if (step.isFinite() && spline?.open?.contains(u - step) != false) (u - step) to abs(step) else null
    }.drop(1).take(STEPS).firstOrNull { (u, step) -> step <= SETTLED * (1.0 + abs(u)) }?.first

    /**
     * Where the section at [v] crosses the cutter nearest to [seed], found without the cutter's slope: where the cutter
     * runs along the blend at [seed], as a round the blended edge runs into, Newton's step there is without end. The
     * cutter is no nearer than its distance from the section's point, so the search steps out both ways by that
     * distance, doubled each time, until the distance changes sign, and finds the crossing between.
     */
    private fun bracketed(v: Double, seed: Double): Double? {
        SectionWork.searches += 1
        val off = OfNumber { u -> outcomeOf { cutter.signedDistance(surface.point(Vec2(u, v))) }.orNull() ?: Double.NaN }
        val start = off(seed)
        if (start == 0.0 || !start.isFinite()) return seed.takeIf { start == 0.0 }
        return probes(seed, abs(start))
            .firstOrNull { u -> off(u).let { it.isFinite() && (it == 0.0 || (it < 0.0) != (start < 0.0)) } }
            ?.let { past -> monotoneRoot(off, minOf(seed, past), maxOf(seed, past)) }
    }

    // A spline's parameter is not a length. Search up to both ends of the contact, including the ends themselves.
    private fun probes(seed: Double, distance: Double): Sequence<Double> {
        val contact = spline
        val span = contact?.open
            ?: return generateSequence(distance) { it * 2.0 }.take(STEPS).flatMap { sequenceOf(seed - it, seed + it) }
        val reach = maxOf(seed - span.start, span.endInclusive - seed)
        val step = distance / contact.edge.derivative(seed).length
        return generateSequence(step) { it * 2.0 }.takeWhile { it > 0.0 && it < reach }
            .flatMap { sequenceOf(seed - it, seed + it) }.filter { it in span }
            .plus(sequenceOf(span.start, span.endInclusive))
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
        val (start, end) = listOf(near to from, nearTo to to).map { (u, v) -> grownSurface.parameters(by.point(surface.point(Vec2(u, v)))) }
        return SectionAcross(grownSurface, grownCutter, start.x, start.y, end.y, end.x)
    }

    /** Moved by [transform]; a reflection may run the surface's parameters the other way, so the ends are found again. */
    override fun transformed(transform: Transform): SectionAcross {
        val moved = surface.transformed(transform)
        if (!transform.reflects) return SectionAcross(moved, cutter.transformed(transform), near, from, to, nearTo)
        val (start, end) = listOf(near to from, nearTo to to).map { (u, v) -> moved.parameters(transform.point(surface.point(Vec2(u, v)))) }
        return SectionAcross(moved, cutter.transformed(transform), start.x, start.y, end.y, end.x)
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

/** The work sections are asked for, counted the same on every machine. */
internal object SectionWork {
    /** How many times a crossing was sought without the cutter's slope. */
    var searches: Long = 0L
}
