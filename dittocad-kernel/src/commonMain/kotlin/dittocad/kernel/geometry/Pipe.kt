package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The surface a ball of [radius] sweeps as its centre runs along [spine]: the circles of that radius round the spine in
 * its normal planes. u is the spine's parameter; v the angle round it from the direction towards the nearest point of
 * [reference], the face the ball rolls on, turning about the spine's direction, wrapping at [seam]. The natural normal
 * points away from the spine. A rolling-ball fillet whose centre path is no line or circle sweeps one.
 */
data class Pipe(val spine: Curve, val radius: Double, val reference: Surface, val seam: Double) : Surface {
    override val periodU: Double? get() = spine.period

    /** The frame round the spine at [u]: its centre and velocity, the direction towards the reference and the one a right angle on. */
    private class Ring(val centre: Vec3, val velocity: Vec3, val toward: Vec3, val across: Vec3, val turnToward: Vec3, val turnAcross: Vec3)

    private fun ring(u: Double): Ring {
        val centre = spine.point(u)
        val velocity = spine.derivative(u)
        val tangent = velocity.normalized()
        val side = if (reference.signedDistance(centre) > 0.0) -1.0 else 1.0
        val toward = reference.gradient(centre) * side
        val across = toward cross tangent
        val turnToward = reference.hessian(centre) * velocity * side
        val turnTangent = spine.curvature(u) * velocity.length
        return Ring(centre, velocity, toward, across, turnToward, (turnToward cross tangent) + (toward cross turnTangent))
    }

    override fun point(uv: Vec2): Vec3 = ring(uv.x).let { it.centre + (it.toward * cos(uv.y) + it.across * sin(uv.y)) * radius }

    override fun normal(uv: Vec2): Vec3 = ring(uv.x).let { it.toward * cos(uv.y) + it.across * sin(uv.y) }

    override fun parameters(p: Vec3): Vec2 {
        val u = spine.parameter(p)
        val ring = ring(u)
        val offset = p - ring.centre
        return Vec2(u, wrapped(atan2(offset dot ring.across, offset dot ring.toward), seam, TWO_PI))
    }

    override fun signedDistance(p: Vec3): Double = p.distanceTo(spine.point(spine.parameter(p))) - radius

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
    }

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> {
        val ring = ring(uv.x)
        val (c, s) = cos(uv.y) to sin(uv.y)
        return ring.velocity + (ring.turnToward * c + ring.turnAcross * s) * radius to (ring.across * c - ring.toward * s) * radius
    }

    /** The circle round the spine at u = [level], measured by its angle; the plane meets the pipe elsewhere too, beyond its reach. */
    override fun scan(level: Double): Scan {
        val ring = ring(level)
        return Scan(ring.centre, ring.velocity.normalized(), null, { parameters(it).y }, radius * SCAN_REACH) { v -> point(Vec2(level, v)) }
    }

    override fun scanLevel(uv: Vec2): Double = uv.x

    override fun transformed(transform: Transform) = Pipe(spine.transformed(transform), radius, reference.transformed(transform), seam)

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Pipe &&
        abs(radius - other.radius) <= tolerance.linear &&
        abs(signedDistance(at)) <= tolerance.linear &&
        abs(other.signedDistance(at)) <= tolerance.linear &&
        spine.coincidesWith(other.spine, tolerance)

    private companion object {
        const val SCAN_REACH = 2.0
    }
}

/**
 * Where a ball rolling with its centre on [spine] touches [surface]: the nearest point of the surface to each point of
 * the spine, which lies a fixed distance off it. The parameter is the spine's.
 */
class ContactCurve internal constructor(val spine: Curve, val surface: Surface) : Curve {
    private val offset = surface.signedDistance(spine.point(0.0))

    override val period: Double? get() = spine.period

    override fun point(t: Double): Vec3 = spine.point(t).let { it - surface.gradient(it) * offset }

    /** The nearest-point map at a fixed distance moves a point by the tangent part of its motion, less the offset's turning. */
    override fun derivative(t: Double): Vec3 {
        val centre = spine.point(t)
        val velocity = spine.derivative(t)
        val normal = surface.gradient(centre)
        return velocity - normal * (normal dot velocity) - surface.hessian(centre) * velocity * offset
    }

    override fun parameter(p: Vec3): Double = spine.parameter(p + surface.gradient(p) * offset)

    override fun transformed(transform: Transform) = ContactCurve(spine.transformed(transform), surface.transformed(transform))

    override fun extremes(axis: Vec3): List<Double> = pieces().flatMap { (from, to, bend) ->
        val rate = { t: Double -> derivative(t).normalized() dot axis }
        rootsOfRate(from to rate(from), to to rate(to), bend, rate)
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (other is ContactCurve && spine.coincidesWith(other.spine, tolerance) && abs(offset - other.offset) <= tolerance.linear)

    /**
     * Spans of the parameter with a proven bound on how far the tangent turns over each. The map to the surface
     * stretches the spine by at most 1 + δ and shrinks it by at most 1 - δ, δ the offset times the surface's curvature,
     * and adds the surface's own bending, so its curvature is at most `((1 + δ)κ + k(1 + 3δ)) / (1 - δ)²`.
     */
    internal fun pieces(): List<Triple<Double, Double, Double>> {
        val span = spine.period ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "contacts along open centre paths are not built yet")
        return (0 until PIECES).map { index ->
            val (from, to) = span * index / PIECES to span * (index + 1) / PIECES
            val (p, q) = point(from) to point(to)
            val bending = surface.curvatureBound((p + q) / 2.0, p.distanceTo(q))
            val stretch = abs(offset) * maxOf(turning(spine.point(from)), turning(spine.point(to))) * HESSIAN_MARGIN
            val curvature =
                ((1 + stretch) * spine.curvatureBound() + bending * (1 + THIRD_ORDER * stretch)) / ((1 - stretch) * (1 - stretch))
            Triple(from, to, if (stretch < 1.0) curvature * p.distanceTo(q) * ARC_PER_CHORD else Double.POSITIVE_INFINITY)
        }
    }

    /**
     * How fast the surface's normal turns as the spine's point moves: the distance function's second derivatives there,
     * bounded by their largest row sum. The map onto the surface shrinks or stretches the spine by that times the offset.
     */
    private fun turning(at: Vec3): Double = surface.hessian(at).let { h ->
        listOf(h.row0, h.row1, h.row2).maxOf { abs(it.x) + abs(it.y) + abs(it.z) }
    }

    override fun toString(): String = "ContactCurve($spine on ${surface::class.simpleName})"

    private companion object {
        const val PIECES = 64

        /** The spine moves a 64th of a turn over a piece, so its Hessian there is taken as at most this much above its ends'. */
        const val HESSIAN_MARGIN = 1.25
        const val THIRD_ORDER = 3.0
    }
}

/** A bound on the curve's curvature everywhere; infinite where none is known. */
internal fun Curve.curvatureBound(): Double = when (this) {
    is Line -> 0.0
    is Circle -> 1.0 / radius
    is Ellipse -> maxOf(major / (minor * minor), minor / (major * major))
    is TorusSection, is MitreSeam, is NormalFoot, is TouchingBranch -> Double.POSITIVE_INFINITY
    is IntersectionCurve -> 1.0 / leastRadius
    is ContactCurve -> pieces().maxOf { (from, to, bend) -> bend / (point(from).distanceTo(point(to)) * ARC_PER_CHORD) }
}

/** A bound on the arc length from [from] to [to]: the chords between its pieces' ends, lengthened as their bends allow. */
internal fun ContactCurve.contactLength(from: Double, to: Double): Double {
    val period = period
    val ends = pieces().map { it.first }.flatMap { end -> period?.let { listOf(end - it, end, end + it) } ?: listOf(end) }
    val inner = ends.filter { it > minOf(from, to) && it < maxOf(from, to) }.sorted()
    return (listOf(minOf(from, to)) + inner + maxOf(from, to)).zipWithNext { a, b -> point(a).distanceTo(point(b)) }.sum() * ARC_PER_CHORD
}
