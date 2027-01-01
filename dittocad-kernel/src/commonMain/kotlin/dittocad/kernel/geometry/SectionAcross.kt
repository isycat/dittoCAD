package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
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

    private class Sample(val t: Double, val u: Double, val tangent: Vec3)

    @Volatile
    private var sampledKept: List<Sample>? = null

    private val extremesByAxis = AxisExtremes()

    private fun sampled(): List<Sample> = sampledKept ?: List(EXTREME_SAMPLES + 1) { it.toDouble() / EXTREME_SAMPLES }.map { t ->
        val uv = at(t)
        Sample(t, uv.x, derivativeAt(uv))
    }.also { sampledKept = it }

    private fun at(t: Double): Vec2 {
        val v = from + (to - from) * t
        val seed = sampledKept?.takeIf { t > 0.0 && t < 1.0 }?.let { samples ->
            val scaled = t * EXTREME_SAMPLES
            val i = scaled.toInt().coerceIn(0, EXTREME_SAMPLES - 1)
            samples[i].u + (samples[i + 1].u - samples[i].u) * (scaled - i)
        } ?: low?.let { start -> high?.let { end -> start + (end - start) * t } } ?: (near + (nearTo - near) * t)
        // A section the cutter misses is searched to the end of every step out: not again at an end already known missed.
        val missed = (t == 0.0 && low == null) || (t == 1.0 && high == null)
        return (if (missed) null else crossing(v, seed))?.let { Vec2(it, v) }
            ?: fail(FailureKind.INVALID_INPUT, "a blend does not reach the face at its end", listOf(surface.point(Vec2(seed, v))))
    }

    private fun crossing(v: Double, seed: Double): Double? {
        SectionWork.crossings += 1
        return outcomeOf {
            val pipe = (surface as? Pipe)?.takeUnless { it.varies }
            if (pipe != null) pipeSecant(pipe, cutter, v, seed) ?: newton(v, seed) else newton(v, seed)
        }.orNull() ?: bracketed(v, seed)
    }

    /** Newton's method on u from [seed]; null where it does not settle, or a step runs off without end. */
    private fun newton(v: Double, seed: Double): Double? {
        val open = spline?.open
        val grad = DoubleArray(3)
        var u = seed
        repeat(STEPS) {
            val uv = Vec2(u, v)
            val p = surface.point(uv)
            val du = surface.derivatives(uv).first
            cutter.gradientInto(p, grad, 0)
            val slope = grad[0] * du.x + grad[1] * du.y + grad[2] * du.z
            val step = cutter.signedDistance(p) / slope
            val next = u - step
            if (!step.isFinite() || (open != null && next !in open)) return null
            u = next
            if (abs(step) <= SETTLED * (1.0 + abs(u))) return u
        }
        return null
    }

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

    // A crossing changes spline span where the cutter meets the ruling at a knot.
    internal fun pieces(a: Double, b: Double): List<Double> {
        val edge = spline?.edge as? BSplineCurve ?: return listOf(a, b)
        if (cutter !is Cylinder || from == to) return listOf(a, b)
        val knots = edge.pieces(low ?: return listOf(a, b), high ?: return listOf(a, b)).drop(1).dropLast(1)
        val cuts = knots.flatMap { u ->
            val start = surface.point(Vec2(u, from))
            val span = surface.point(Vec2(u, to)) - start
            if (span.length == 0.0) return@flatMap emptyList()
            throughRound(Line(start, span.normalized()), cutter, Tolerance.DEFAULT).map { it / span.length }
        }.filter { it > minOf(a, b) && it < maxOf(a, b) }.distinct()
        return listOf(a) + (if (a < b) cuts.sorted() else cuts.sortedDescending()) + b
    }

    override fun point(t: Double): Vec3 = surface.point(at(t))

    /** Across the section, less the drift along the blend that keeps the point on the cutter. */
    override fun derivative(t: Double): Vec3 = derivativeAt(at(t))

    private fun derivativeAt(uv: Vec2): Vec3 {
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

    override fun transformed(transform: Transform): SectionAcross {
        val moved = surface.transformed(transform)
        val cut = cutter.transformed(transform)
        if (!transform.reflects) return SectionAcross(moved, cut, near, from, to, nearTo)
        // Reflection reverses a pipe's angle. Wrapping the ends separately can select the other arc.
        if (surface is Pipe) return SectionAcross(moved, cut, near, -from, -to, nearTo)
        val (start, end) = listOf(near to from, nearTo to to).map { (u, v) -> moved.parameters(transform.point(surface.point(Vec2(u, v)))) }
        return SectionAcross(moved, cut, start.x, start.y, end.y, end.x)
    }

    /** Where the tangent's share along [axis] changes sign, bracketed between evenly spread fractions across. */
    override fun extremes(axis: Vec3): List<Double> = extremesByAxis.of(axis) {
        val rate = OfNumber { t -> derivative(t) dot axis }
        sampled().zipWithNext().mapNotNull { (a, b) ->
            val fa = a.tangent dot axis
            val fb = b.tangent dot axis
            if ((fa <= 0.0) != (fb <= 0.0)) monotoneRoot(rate, a.t, b.t, fa, fb) else null
        }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is SectionAcross && surface == other.surface && cutter == other.cutter &&
                matchesEnd(other, 0.0, tolerance) && matchesEnd(other, 1.0, tolerance)
            )

    private fun matchesEnd(other: SectionAcross, t: Double, tolerance: Tolerance): Boolean {
        val p = point(t)
        return other.point(other.parameter(p)).distanceTo(p) <= tolerance.linear
    }

    override fun toString(): String = "SectionAcross(${cutter::class.simpleName} across ${surface::class.simpleName})"

    internal companion object {
        const val STEPS = 40
        const val SETTLED = 1e-12
        const val EXTREME_SAMPLES = 32
    }
}

/** Secant steps on a constant-radius [pipe] towards [cutter] from [seed]: avoids spine curvature and offset Hessians inside root finding. */
private fun pipeSecant(pipe: Pipe, cutter: Surface, v: Double, seed: Double): Double? {
    val p0 = pipe.point(Vec2(seed, v))
    val f0 = cutter.signedDistance(p0)
    if (!f0.isFinite()) return null
    val firstStep = if (f0 == 0.0) 0.0 else f0 / (cutter.gradient(p0) dot pipe.velocityAt(seed))
    return if (!firstStep.isFinite()) null else pipe.secantFrom(cutter, v, seed, f0, firstStep)
}

private fun Pipe.secantFrom(cutter: Surface, v: Double, startU: Double, startF: Double, firstStep: Double): Double? {
    var prevU = startU
    var prevF = startF
    var u = prevU - firstStep
    var settled: Double? = u.takeIf { abs(firstStep) <= SectionAcross.SETTLED * (1.0 + abs(u)) }
    var remaining = SectionAcross.STEPS - 1
    while (settled == null && remaining-- > 0) {
        val f = cutter.signedDistance(point(Vec2(u, v)))
        val step = if (f.isFinite() && f != prevF) (u - prevU) * f / (f - prevF) else Double.NaN
        when {
            !f.isFinite() -> remaining = 0
            f == 0.0 || (f == prevF && abs(f) <= Tolerance.DEFAULT.linear) -> settled = u
            !step.isFinite() -> remaining = 0
            else -> {
                prevU = u
                prevF = f
                u -= step
                if (abs(step) <= SectionAcross.SETTLED * (1.0 + abs(u))) settled = u
            }
        }
    }
    return settled
}

/** Extremes cached for the three coordinate axes and the most recently asked scan direction. */
private class AxisExtremes {
    @Volatile
    private var x: List<Double>? = null

    @Volatile
    private var y: List<Double>? = null

    @Volatile
    private var z: List<Double>? = null

    @Volatile
    private var last: Pair<Vec3, List<Double>>? = null

    fun of(axis: Vec3, find: () -> List<Double>): List<Double> = when (axis) {
        Vec3.X -> x ?: find().also { x = it }
        Vec3.Y -> y ?: find().also { y = it }
        Vec3.Z -> z ?: find().also { z = it }
        else -> last?.takeIf { it.first == axis }?.second ?: find().also { last = axis to it }
    }
}

/** The work sections are asked for, counted the same on every machine. */
internal object SectionWork {
    /** How many times a crossing was sought without the cutter's slope. */
    var searches: Long = 0L

    /** How many times a section crossing was solved along the blend. */
    var crossings: Long = 0L
}
