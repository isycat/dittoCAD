package dittocad.exchange.step

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.clamped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The surfaces a STEP file sweeps from a curve: SURFACE_OF_LINEAR_EXTRUSION, a curve carried along a vector, and
 * SURFACE_OF_REVOLUTION, a curve turned about an axis. Each is read exactly: as the plane, cylinder, cone, sphere or
 * torus it is where it is one, and otherwise as the rational B-spline it is, the curve's own spline carried or turned.
 * A swept surface reaches without end along a line; it is held as far as [Reach] says the solid's vertices go, and as
 * far again, which no face of the solid passes.
 */
internal object StepSwept {
    /** How far a solid reaches along a line: the parameters of the line its vertices lie between, widened by half each way. */
    fun interface Reach {
        fun along(origin: Vec3, direction: Vec3): ClosedFloatingPointRange<Double>
    }

    /**
     * A swept surface, and whether its normal runs against the surface STEP defines: σu × σv, u along the curve and v
     * along the vector for an extrusion, u round the axis and v along the curve for a revolution.
     */
    class Swept(val surface: Surface, val turned: Boolean)

    /** The surface [profile] sweeps carried along [vector] (its length is the parameter's unit). */
    fun extrusion(profile: Curve, vector: Vec3, reach: Reach): Swept {
        val along = vector.normalized()
        val spline = splineOf(profile, reach)
        val (low, high) = reach.along(spline.point(spline.from), along).let { it.start to it.endInclusive }
        val net = spline.points.map { p -> listOf(p + along * low, p + along * high) }
        val weights = spline.weights?.map { listOf(it, it) }
        // A closed profile written periodic, its knots running past its domain, is clamped as a surface read from a file
        // is: the wall then closes on itself by its net, its first row of points its last.
        val exact = BSplineSurface(spline.degree, 1, spline.knots, listOf(low, low, high, high), net, weights).clamped()
        val closed = when (profile) {
            is Line -> Plane(Frame.fromZ(profile.origin, profile.direction cross along, profile.direction))
            is Circle -> if (abs(abs(profile.frame.z dot along) - 1.0) <=
                PARALLEL
            ) {
                Cylinder(Frame.fromZ(profile.frame.origin, along, profile.frame.x), profile.radius)
            } else {
                null
            }
            else -> null
        }
        return closed?.let { matched(it, exact) } ?: Swept(exact, false)
    }

    /** The surface [profile] sweeps turned a whole turn right-handed about the axis through [origin] along [axis]. */
    fun revolution(profile: Curve, origin: Vec3, axis: Vec3, reach: Reach): Swept {
        val a = axis.normalized()
        val spline = splineOf(profile, reach)
        val x = spline.points.map { (it - origin) - a * ((it - origin) dot a) }.maxBy { it.length }.takeIf { it.length > 0.0 }?.normalized()
            ?: a.anyPerpendicular()
        val y = a cross x
        val net = (0..QUARTERS * 2).map { k ->
            val angle = k * PI / QUARTERS
            val reachOut = if (k % 2 == 0) 1.0 else sqrt(2.0)
            spline.points.map { p ->
                val local = p - origin
                val height = local dot a
                val (px, py) = (local dot x) to (local dot y)
                // The point turned by the angle, its distance from the axis stretched at a quarter's middle, as a circle's net is.
                val (c, s) = cos(angle) to sin(angle)
                origin + a * height + (x * (px * c - py * s) + y * (px * s + py * c)) * reachOut
            }
        }
        val weights = (0..QUARTERS * 2).map { k ->
            val round = if (k % 2 == 0) 1.0 else sqrt(2.0) / 2
            spline.points.indices.map { round * (spline.weights?.get(it) ?: 1.0) }
        }
        val knotsU =
            listOf(0.0, 0.0, 0.0) + (1 until QUARTERS).flatMap { listOf(it * PI / 2, it * PI / 2) } + listOf(2 * PI, 2 * PI, 2 * PI)
        val exact = BSplineSurface(2, spline.degree, knotsU, spline.knots, net, weights).clamped()
        // A profile that crosses the axis, as a whole circle about its diameter, sweeps its surface twice, facing in on
        // the far side: it is compared where the profile lies furthest from the axis, the side that sets the turn.
        val furthest = (0..PROFILE_SAMPLES).map { spline.from + (spline.to - spline.from) * it / PROFILE_SAMPLES }
            .maxBy { t -> spline.point(t).let { (it - origin) - a * ((it - origin) dot a) }.length }
        return closedRevolution(profile, origin, a)?.let { matched(it, exact, Vec2(PI * SAMPLED_TURN, furthest)) } ?: Swept(exact, false)
    }

    /** The plane, cylinder, cone, sphere or torus [profile] turns into about the axis, where it lies in a plane holding the axis. */
    private fun closedRevolution(profile: Curve, origin: Vec3, a: Vec3): Surface? {
        val height = { p: Vec3 -> (p - origin) dot a }
        val out = { p: Vec3 -> ((p - origin) - a * height(p)).length }
        return when (profile) {
            is Line -> {
                val w = profile.direction.normalized()
                if (abs((profile.origin - origin) dot (w cross a)) > COPLANAR * maxOf(1.0, (profile.origin - origin).length)) return null
                val (p0, p1) = profile.origin to profile.origin + w
                val (z0, z1) = height(p0) to height(p1)
                val (r0, r1) = out(p0) to out(p1)
                when {
                    abs(z1 - z0) <= PARALLEL -> Plane(Frame.fromZ(origin + a * z0, a))
                    abs(r1 - r0) <= PARALLEL -> Cylinder(Frame.fromZ(origin, a), r0)
                    else -> Cone(Frame.fromZ(origin + a * z0, a), r0, (r1 - r0) / (z1 - z0))
                }
            }
            is Circle -> {
                val centre = profile.frame.origin
                val inPlane = abs(profile.frame.z dot a) <= PARALLEL &&
                    abs((centre - origin) dot profile.frame.z) <= COPLANAR * maxOf(1.0, (centre - origin).length)
                when {
                    !inPlane -> null
                    out(
                        centre,
                    ) <= COPLANAR * maxOf(1.0, profile.radius) -> Sphere(Frame.fromZ(origin + a * height(centre), a), profile.radius)
                    else -> Torus(Frame.fromZ(origin + a * height(centre), a), out(centre), profile.radius)
                }
            }
            else -> null
        }
    }

    /**
     * [closed] where it is the surface [exact] is, with whether its normal runs against the swept surface's, both
     * compared at a point of the swept surface; null where it is not that surface.
     */
    private fun matched(
        closed: Surface,
        exact: BSplineSurface,
        uv: Vec2 = Vec2(within(exact.spanU, SAMPLED_SHARE), within(exact.spanV, 1.0 - SAMPLED_SHARE)),
    ): Swept? {
        val at = exact.point(uv)
        if (abs(closed.signedDistance(at)) > COPLANAR * maxOf(1.0, at.length)) return null
        return Swept(closed, (closed.normal(closed.parameters(at)) dot exact.normal(uv)) < 0.0)
    }

    /** [curve] as a B-spline exactly: a line between where the solid reaches along it, a circle or an ellipse whole. */
    private fun splineOf(curve: Curve, reach: Reach): BSplineCurve = when (curve) {
        is BSplineCurve -> curve
        is Line -> reach.along(curve.origin, curve.direction).let { range ->
            BSplineCurve(
                1,
                listOf(range.start, range.start, range.endInclusive, range.endInclusive),
                listOf(curve.point(range.start), curve.point(range.endInclusive)),
            )
        }
        is Circle -> ellipse(curve.frame, curve.radius, curve.radius)
        is Ellipse -> ellipse(curve.frame, curve.major, curve.minor)
        else -> throw StepException("a surface swept from a ${curve::class.simpleName} is not read yet")
    }

    /** A whole ellipse of [major] along [frame]'s x and [minor] along its y as a rational quadratic, in four quarters. */
    private fun ellipse(frame: Frame, major: Double, minor: Double): BSplineCurve {
        val points = (0..QUARTERS * 2).map { k ->
            val angle = k * PI / QUARTERS
            val stretch = if (k % 2 == 0) 1.0 else sqrt(2.0)
            frame.origin + frame.x * (major * cos(angle) * stretch) + frame.y * (minor * sin(angle) * stretch)
        }
        val weights = (0..QUARTERS * 2).map { if (it % 2 == 0) 1.0 else sqrt(2.0) / 2 }
        val knots = listOf(0.0, 0.0, 0.0) + (1 until QUARTERS).flatMap { listOf(it * PI / 2, it * PI / 2) } + listOf(2 * PI, 2 * PI, 2 * PI)
        return BSplineCurve(2, knots, points, weights)
    }

    /** The parameter [share] of the way through [span]. */
    private fun within(span: ClosedFloatingPointRange<Double>, share: Double) = span.start + (span.endInclusive - span.start) * share

    /** Where along a span, as a share of it, a swept surface is compared with the closed form it may be: off any seam or end. */
    private const val SAMPLED_SHARE = 1.0 / 3.0

    /** The turn, as a share of a half turn, at which a surface of revolution is compared with its closed form. */
    private const val SAMPLED_TURN = 1.0 / 3.0

    /** Points of a profile weighed for the one furthest from the axis. */
    private const val PROFILE_SAMPLES = 64

    /** A whole turn as a rational spline is drawn in quarters. */
    private const val QUARTERS = 4

    /** Directions whose dot product is within this of 1, or of 0, are taken as parallel, or square. */
    private const val PARALLEL = 1e-9

    /** A point within this share of its distance from the origin, or of a millimetre, of a plane or surface lies on it. */
    private const val COPLANAR = 1e-9
}
