package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** An unbounded analytic surface with a natural normal. Faces bound one and say which side is out. */
sealed interface Surface {
    /** The span of u after which the surface repeats, or null. */
    val periodU: Double?

    /** The span of v after which the surface repeats, as round a torus's tube, or null. */
    val periodV: Double? get() = null

    /**
     * Whether the surface's points are linear in v: it runs straight along v, and what is integrated over it is a
     * polynomial in v.
     */
    val linearInV: Boolean get() = false

    fun point(uv: Vec2): Vec3

    /** The unit natural normal. */
    fun normal(uv: Vec2): Vec3

    /** The parameters of the point on the surface nearest [p]. */
    fun parameters(p: Vec3): Vec2

    /** Distance from the surface, positive on the side the natural normal points to. */
    fun signedDistance(p: Vec3): Double

    /** The rate of u along the direction [tangent] at [uv]. */
    fun uRate(uv: Vec2, tangent: Vec3): Double

    /** The derivatives of position with respect to u and v, whose cross product is the area element. */
    fun derivatives(uv: Vec2): Pair<Vec3, Vec3>

    /** The scan through surface coordinate [level]: the curve of constant level, running towards increasing height. */
    fun scan(level: Double): Scan

    /** The scan level of a point on the surface. */
    fun scanLevel(uv: Vec2): Double

    fun transformed(transform: Transform): Surface

    /** Whether this surface and [other] are the same point set near [at], within [tolerance]. */
    fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean
}

/**
 * [Surface.signedDistance] of the point ([x], [y], [z]): no point made where a formula gives it, for a search asking it
 * often, and the same number the point gives.
 */
fun Surface.signedDistance(x: Double, y: Double, z: Double): Double = when (this) {
    is Plane -> signedDistance(x, y, z)
    is Cylinder -> signedDistance(x, y, z)
    is Sphere -> signedDistance(x, y, z)
    is Torus -> signedDistance(x, y, z)
    is Cone -> signedDistance(x, y, z)
    else -> signedDistance(Vec3(x, y, z))
}

/**
 * Whether this surface carried along [way] lies where it lay near [at], a point of it: a plane along itself, a
 * cylinder along its axis. A flat or round one is asked at its own point nearest [at], the middle of an edge a file may
 * draw off it by more than the tolerance. A ruled one does where both its curves are straight that way, as those of a
 * chamfer between a wall and a shaft's round.
 */
fun Surface.runsAlong(way: Vec3, tolerance: Tolerance, at: Vec3): Boolean {
    if (this is Ruled) {
        val u = parameters(at).x
        return listOf(first, second).all { curve ->
            listOf(way / 2.0, way).map { curve.point(u) + it }.all { curve.point(curve.parameter(it)).distanceTo(it) <= tolerance.linear }
        }
    }
    val on = if (this is Plane || this is Cylinder) point(parameters(at)) else at
    return coincidesWith(transformed(Transform.translation(way)), tolerance, on)
}

/**
 * Whether the surface is flat: a plane, or a B-spline whose control points all lie in one plane within [tolerance], as
 * a file may write a flat face, or the offset of one.
 */
internal fun Surface.isFlat(tolerance: Tolerance): Boolean = when (this) {
    is Plane -> true
    is BSplineSurface -> net.flatten().let { points -> inOnePlane(points, tolerance.linear) }
    is OffsetSurface -> base.isFlat(tolerance)
    else -> false
}

/** Whether [points] all lie within [within] of the plane through the first of them and the two spread widest from it. */
private fun inOnePlane(points: List<Vec3>, within: Double): Boolean {
    val first = points.first()
    val far = points.maxBy { it.distanceTo(first) }
    val normal = points.map { (it - first) cross (far - first) }.maxBy { it.length }
    return normal.length > 0.0 && normal.normalized().let { n -> points.all { abs((it - first) dot n) <= within } }
}

/**
 * Whether a point this surface's net closes to, a side of it brought to one point, lies within [reach] of [p] and so
 * many times as far again as a bend is not measured within ([SurfaceBends.closesWithin]). Only a B-spline surface
 * is asked: a cone's apex and the point a torus closes to are bounded about their axes.
 */
internal fun Surface.closesWithin(p: Vec3, reach: Double): Boolean = when (this) {
    is BSplineSurface -> bends.closesWithin(p, reach)
    is OffsetSurface -> base.closesWithin(p, reach + abs(distance))
    else -> false
}

/**
 * A bound on the principal curvatures of the surface's points within [reach] of [p]; infinite where none holds. A torus
 * bends most round its tube or along its inner equator, or without bound at the point one as wide as its tube closes
 * to; a cone round its axis, by the cosine of its slope over the
 * distance from the axis, without bound at its apex.
 */
internal fun Surface.curvatureBound(p: Vec3, reach: Double): Double = when (this) {
    is Plane -> 0.0
    is Cylinder -> 1.0 / radius
    is Sphere -> 1.0 / radius
    is Torus -> {
        // Round its axis it bends by no more than one over the distance from it, as a cone does: by no more than its
        // hole's radius allows where it has a hole, and without bound only at the axis of one that closes to a point.
        val nearest = frame.offAxis(p) - reach
        val round = if (nearest > 0.0) 1.0 / nearest else Double.POSITIVE_INFINITY
        maxOf(1.0 / minor, if (major > minor) minOf(round, 1.0 / (major - minor)) else round)
    }
    is Cone -> {
        val nearest = frame.offAxis(p) - reach
        if (nearest > 0.0) 1.0 / (nearest * sqrt(1.0 + slope * slope)) else Double.POSITIVE_INFINITY
    }
    is Pipe -> if (law != null) {
        easedCurvature(p, reach)
    } else if (rate != 0.0) {
        // A canal surface's second curvature is not bounded yet, so nothing is proven to cross it.
        Double.POSITIVE_INFINITY
    } else {
        val spineBend = spine.curvatureNear(p, reach + radius)
        val along = if (spineBend * radius < 1.0) spineBend / (1.0 - spineBend * radius) else Double.POSITIVE_INFINITY
        // A ball nearly as wide as its spine bends, or wider, draws the tube together only off the arc between its
        // contacts: there it bends without bound, on the arc no more than the surfaces a traced spine runs between allow.
        val own = when {
            along <= 1.0 / radius -> along
            spine is IntersectionCurve -> minOf(along, ringBound(spine, p, reach))
            spine is Ellipse && along.isInfinite() -> spine.bendAlongTube(p, reach)
            else -> along
        }
        maxOf(1.0 / radius, own)
    }
    is Ruled -> bendBound(p, reach)
    is BSplineSurface -> bends.bound(p, reach)
    is OffsetSurface -> bendBound(p, reach)
}

/**
 * A path across a surface, cut out by a plane: points of the surface on the plane, and on the right side of it where
 * the plane meets the surface twice, make the path, and [height] measures along it.
 */
class Scan(
    private val planePoint: Vec3,
    private val planeNormal: Vec3,
    private val side: Vec3?,
    private val heightOf: (Vec3) -> Double,
    private val reach: Double = Double.POSITIVE_INFINITY,
    private val surfacePoint: (Double) -> Vec3,
) {
    /** A path whose height is the distance along [along]. */
    constructor(planePoint: Vec3, planeNormal: Vec3, along: Vec3, side: Vec3?, surfacePoint: (Double) -> Vec3) :
        this(planePoint, planeNormal, side, LinearHeight(planePoint, along), surfacePoint = surfacePoint)

    private class LinearHeight(val origin: Vec3, val along: Vec3) : (Vec3) -> Double {
        override fun invoke(p: Vec3): Double = (p - origin) dot along
    }

    // True if every crossing counts, false if none counts, null if the crossing points decide.
    internal fun beyond(box: Aabb, height: Double, up: Boolean, margin: Double): Boolean? {
        val along = (heightOf as? LinearHeight)?.along ?: return null
        val direction = if (up) along else -along
        val limit = if (up) height else -height
        return when {
            box.reachAlong(planePoint, direction) < limit - margin -> false
            side != null && box.reachAlong(planePoint, side) < -margin -> false
            side != null && box.reachAlong(planePoint, -side) >= -margin -> null
            else -> true.takeIf { box.reachAlong(planePoint, -direction) < -limit - margin }
        }
    }

    /** The signed distance of [p] from the plane. Curves crossing the path change its sign. */
    fun offset(p: Vec3): Double = offset(p.x, p.y, p.z)

    /** [offset] of the point ([x], [y], [z]), as the vectors work it: no point made, for a root sought along a curve. */
    fun offset(x: Double, y: Double, z: Double): Double =
        (x - planePoint.x) * planeNormal.x + (y - planePoint.y) * planeNormal.y + (z - planePoint.z) * planeNormal.z

    internal val origin: Vec3 get() = planePoint

    val normal: Vec3 get() = planeNormal

    /** Whether [p], on the plane, lies on the path rather than across the surface from it. */
    fun accepts(p: Vec3): Boolean = (side == null || ((p - planePoint) dot side) > 0.0) && p.distanceTo(planePoint) <= reach

    fun height(p: Vec3): Double = heightOf(p)

    /** Whether all of [box] lies on one side of the plane, more than [margin] from it, so nothing in it crosses the path. */
    fun clears(box: Aabb, margin: Double): Boolean {
        val reach = abs(planeNormal.x) * ((box.maxX - box.minX) / 2.0) +
            abs(planeNormal.y) * ((box.maxY - box.minY) / 2.0) +
            abs(planeNormal.z) * ((box.maxZ - box.minZ) / 2.0)
        val dist = offset((box.minX + box.maxX) / 2.0, (box.minY + box.maxY) / 2.0, (box.minZ + box.maxZ) / 2.0)
        return abs(dist) > reach + margin
    }

    fun pointAt(height: Double): Vec3 = surfacePoint(height)
}

/** A plane through [frame]'s origin, with [frame]'s z axis as natural normal and x and y as u and v. */
data class Plane(val frame: Frame) : Surface {
    override val periodU: Double? get() = null

    override val linearInV: Boolean get() = true

    // A coordinate at a time, in the order the vector sum takes: the same point, no vector made on the way.
    override fun point(uv: Vec2): Vec3 {
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        return Vec3(o.x + x.x * uv.x + y.x * uv.y, o.y + x.y * uv.x + y.y * uv.y, o.z + x.z * uv.x + y.z * uv.y)
    }

    override fun normal(uv: Vec2): Vec3 = frame.z

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        return Vec2(offset dot frame.x, offset dot frame.y)
    }

    override fun signedDistance(p: Vec3): Double = signedDistance(p.x, p.y, p.z)

    // A coordinate at a time, as (p - origin) · z works it out.
    fun signedDistance(x: Double, y: Double, z: Double): Double {
        val ox = x - frame.origin.x
        val oy = y - frame.origin.y
        val oz = z - frame.origin.z
        return ox * frame.z.x + oy * frame.z.y + oz * frame.z.z
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double = tangent dot frame.x

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = frame.x to frame.y

    override fun scan(level: Double): Scan {
        val start = frame.origin + frame.y * level
        return Scan(start, frame.y, frame.x, null) { height -> start + frame.x * height }
    }

    override fun scanLevel(uv: Vec2): Double = uv.y

    // Keeping z, the normal, as the plane's own: a reflection turns y round instead.
    override fun transformed(transform: Transform) = Plane(frame.transformedKeepingZ(transform))

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Plane &&
        (frame.z cross other.frame.z).length <= tolerance.angular &&
        abs(other.signedDistance(at)) <= tolerance.linear &&
        abs(signedDistance(at)) <= tolerance.linear
}

/** A cylinder of [radius] around [frame]'s z axis; u is the angle from x, v the height, the natural normal outward. */
data class Cylinder(val frame: Frame, val radius: Double) : Surface {
    /** Whether [p] lies on the axis: two cylinders of one radius touching along a line share no more than that line. */
    private fun onAxis(p: Vec3, tolerance: Tolerance): Boolean = ((p - frame.origin) cross frame.z).length <= tolerance.linear

    override val periodU: Double get() = TWO_PI

    override val linearInV: Boolean get() = true

    private fun radial(u: Double): Vec3 = frame.x * cos(u) + frame.y * sin(u)

    private fun circumferential(u: Double): Vec3 = frame.y * cos(u) - frame.x * sin(u)

    // A coordinate at a time, in the order the vector sum takes: the same point, no vector made on the way.
    override fun point(uv: Vec2): Vec3 {
        val c = cos(uv.x)
        val s = sin(uv.x)
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        val z = frame.z
        val v = uv.y
        return Vec3(
            o.x + (x.x * c + y.x * s) * radius + z.x * v,
            o.y + (x.y * c + y.y * s) * radius + z.y * v,
            o.z + (x.z * c + y.z * s) * radius + z.z * v,
        )
    }

    override fun normal(uv: Vec2): Vec3 = radial(uv.x)

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        return Vec2(wrapped(atan2(offset dot frame.y, offset dot frame.x), 0.0, TWO_PI), offset dot frame.z)
    }

    override fun signedDistance(p: Vec3): Double = signedDistance(p.x, p.y, p.z)

    // A coordinate at a time, as the offset from the axis, less its height along it, works it out.
    fun signedDistance(x: Double, y: Double, z: Double): Double {
        val ox = x - frame.origin.x
        val oy = y - frame.origin.y
        val oz = z - frame.origin.z
        val height = ox * frame.z.x + oy * frame.z.y + oz * frame.z.z
        val ax = ox - frame.z.x * height
        val ay = oy - frame.z.y * height
        val az = oz - frame.z.z * height
        return sqrt(ax * ax + ay * ay + az * az) - radius
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double = (tangent dot circumferential(uv.x)) / radius

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = circumferential(uv.x) * radius to frame.z

    override fun scan(level: Double): Scan =
        Scan(frame.origin, frame.z cross radial(level), frame.z, radial(level)) { height -> point(Vec2(level, height)) }

    override fun scanLevel(uv: Vec2): Double = uv.x

    override fun transformed(transform: Transform) = Cylinder(frame.transformed(transform), radius)

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Cylinder &&
        abs(radius - other.radius) <= tolerance.linear &&
        (frame.z cross other.frame.z).length <= tolerance.angular &&
        onAxis(other.frame.origin, tolerance) &&
        abs(other.signedDistance(at)) <= tolerance.linear &&
        abs(signedDistance(at)) <= tolerance.linear
}

/** A sphere about [frame]'s origin, u the longitude about z and v the latitude; a face may have a pole on z at a corner. */
data class Sphere(val frame: Frame, val radius: Double) : Surface {
    override val periodU: Double get() = TWO_PI

    private fun around(u: Double): Vec3 = frame.x * cos(u) + frame.y * sin(u)

    private fun circumferential(u: Double): Vec3 = frame.y * cos(u) - frame.x * sin(u)

    private fun radial(uv: Vec2): Vec3 = around(uv.x) * cos(uv.y) + frame.z * sin(uv.y)

    // A coordinate at a time, in the order the vector sum takes: the same point, no vector made on the way.
    override fun point(uv: Vec2): Vec3 {
        val c = cos(uv.x)
        val s = sin(uv.x)
        val cv = cos(uv.y)
        val sv = sin(uv.y)
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        val z = frame.z
        return Vec3(
            o.x + ((x.x * c + y.x * s) * cv + z.x * sv) * radius,
            o.y + ((x.y * c + y.y * s) * cv + z.y * sv) * radius,
            o.z + ((x.z * c + y.z * s) * cv + z.z * sv) * radius,
        )
    }

    override fun normal(uv: Vec2): Vec3 = radial(uv)

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        val across = hypot(offset dot frame.x, offset dot frame.y)
        return Vec2(wrapped(atan2(offset dot frame.y, offset dot frame.x), 0.0, TWO_PI), atan2(offset dot frame.z, across))
    }

    override fun signedDistance(p: Vec3): Double = signedDistance(p.x, p.y, p.z)

    // A coordinate at a time, as the distance from the centre works it out.
    fun signedDistance(x: Double, y: Double, z: Double): Double {
        val ox = x - frame.origin.x
        val oy = y - frame.origin.y
        val oz = z - frame.origin.z
        return sqrt(ox * ox + oy * oy + oz * oz) - radius
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double = (tangent dot circumferential(uv.x)) / (radius * cos(uv.y))

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> =
        circumferential(uv.x) * (radius * cos(uv.y)) to (frame.z * cos(uv.y) - around(uv.x) * sin(uv.y)) * radius

    /** The meridian at longitude [level], from pole to pole, measured by height along the z axis. */
    override fun scan(level: Double): Scan = Scan(frame.origin, frame.z cross around(level), frame.z, around(level)) { height ->
        val sine = (height / radius).coerceIn(-1.0, 1.0)
        frame.origin + around(level) * (radius * sqrt(1.0 - sine * sine)) + frame.z * (radius * sine)
    }

    override fun scanLevel(uv: Vec2): Double = uv.x

    override fun transformed(transform: Transform) = Sphere(frame.transformed(transform), radius)

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Sphere &&
        abs(radius - other.radius) <= tolerance.linear &&
        frame.origin.distanceTo(other.frame.origin) <= tolerance.linear
}

/** A torus about [frame]'s z axis: u the angle about the axis, v the angle round the tube from outward, wrapping at [seam]. */
data class Torus(val frame: Frame, val major: Double, val minor: Double, val seam: Double = -PI) : Surface {
    override val periodU: Double get() = TWO_PI

    override val periodV: Double get() = TWO_PI

    private fun around(u: Double): Vec3 = frame.x * cos(u) + frame.y * sin(u)

    private fun circumferential(u: Double): Vec3 = frame.y * cos(u) - frame.x * sin(u)

    private fun tube(uv: Vec2): Vec3 = around(uv.x) * cos(uv.y) + frame.z * sin(uv.y)

    // A coordinate at a time, in the order the vector sum takes: the same point, no vector made on the way.
    override fun point(uv: Vec2): Vec3 {
        val c = cos(uv.x)
        val s = sin(uv.x)
        val cv = cos(uv.y)
        val sv = sin(uv.y)
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        val z = frame.z
        val ax = x.x * c + y.x * s
        val ay = x.y * c + y.y * s
        val az = x.z * c + y.z * s
        return Vec3(
            o.x + ax * major + (ax * cv + z.x * sv) * minor,
            o.y + ay * major + (ay * cv + z.y * sv) * minor,
            o.z + az * major + (az * cv + z.z * sv) * minor,
        )
    }

    override fun normal(uv: Vec2): Vec3 = tube(uv)

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        val across = hypot(offset dot frame.x, offset dot frame.y) - major
        val v = wrapped(atan2(offset dot frame.z, across), seam, TWO_PI)
        return Vec2(wrapped(atan2(offset dot frame.y, offset dot frame.x), 0.0, TWO_PI), v)
    }

    override fun signedDistance(p: Vec3): Double = signedDistance(p.x, p.y, p.z)

    // A coordinate at a time, as the offset from the centre in the frame works it out.
    fun signedDistance(x: Double, y: Double, z: Double): Double {
        val ox = x - frame.origin.x
        val oy = y - frame.origin.y
        val oz = z - frame.origin.z
        return hypot(
            hypot((ox * frame.x.x + oy * frame.x.y + oz * frame.x.z), (ox * frame.y.x + oy * frame.y.y + oz * frame.y.z)) - major,
            (
                ox *
                    frame.z.x +
                    oy * frame.z.y +
                    oz * frame.z.z
                ),
        ) -
            minor
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double = (tangent dot circumferential(uv.x)) / (major + minor * cos(uv.y))

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> =
        circumferential(uv.x) * (major + minor * cos(uv.y)) to (frame.z * cos(uv.y) - around(uv.x) * sin(uv.y)) * minor

    /** The tube's circle at angle [level], measured by its angle from the seam. */
    override fun scan(level: Double): Scan =
        Scan(frame.origin, frame.z cross around(level), around(level), { parameters(it).y }) { v -> point(Vec2(level, v)) }

    override fun scanLevel(uv: Vec2): Double = uv.x

    // A reflection runs v the other way round the tube, so the seam moves to where its points went.
    override fun transformed(transform: Transform) =
        Torus(frame.transformed(transform), major, minor, if (transform.reflects) -seam - TWO_PI else seam)

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Torus &&
        abs(major - other.major) <= tolerance.linear &&
        abs(minor - other.minor) <= tolerance.linear &&
        frame.origin.distanceTo(other.frame.origin) <= tolerance.linear &&
        (frame.z cross other.frame.z).length <= tolerance.angular
}

/** A cone about [frame]'s z axis, of [radius] in its xy plane, growing by [slope] per unit of height; u the angle, v the height. */
data class Cone(val frame: Frame, val radius: Double, val slope: Double) : Surface {
    override val periodU: Double get() = TWO_PI

    override val linearInV: Boolean get() = true

    private fun around(u: Double): Vec3 = frame.x * cos(u) + frame.y * sin(u)

    private fun circumferential(u: Double): Vec3 = frame.y * cos(u) - frame.x * sin(u)

    private fun at(v: Double): Double = radius + slope * v

    // A coordinate at a time, in the order the vector sum takes: the same point, no vector made on the way.
    override fun point(uv: Vec2): Vec3 {
        val c = cos(uv.x)
        val s = sin(uv.x)
        val r = at(uv.y)
        val v = uv.y
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        val z = frame.z
        return Vec3(
            o.x + (x.x * c + y.x * s) * r + z.x * v,
            o.y + (x.y * c + y.y * s) * r + z.y * v,
            o.z + (x.z * c + y.z * s) * r + z.z * v,
        )
    }

    override fun normal(uv: Vec2): Vec3 = (around(uv.x) - frame.z * slope).normalized()

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        val across = hypot(offset dot frame.x, offset dot frame.y)
        val height = ((offset dot frame.z) + slope * (across - radius)) / (1.0 + slope * slope)
        return Vec2(wrapped(atan2(offset dot frame.y, offset dot frame.x), 0.0, TWO_PI), height)
    }

    override fun signedDistance(p: Vec3): Double = signedDistance(p.x, p.y, p.z)

    // A coordinate at a time, as the offset from the apex in the frame works it out.
    fun signedDistance(x: Double, y: Double, z: Double): Double {
        val ox = x - frame.origin.x
        val oy = y - frame.origin.y
        val oz = z - frame.origin.z
        return (
            hypot((ox * frame.x.x + oy * frame.x.y + oz * frame.x.z), (ox * frame.y.x + oy * frame.y.y + oz * frame.y.z)) -
                at((ox * frame.z.x + oy * frame.z.y + oz * frame.z.z))
            ) /
            sqrt(1.0 + slope * slope)
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double = (tangent dot circumferential(uv.x)) / at(uv.y)

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = circumferential(uv.x) * at(uv.y) to around(uv.x) * slope + frame.z

    override fun scan(level: Double): Scan =
        Scan(frame.origin, frame.z cross around(level), frame.z, around(level)) { height -> point(Vec2(level, height)) }

    override fun scanLevel(uv: Vec2): Double = uv.x

    // A reflection turns the axis round, so the cone widens the other way along it.
    override fun transformed(transform: Transform) = Cone(frame.transformed(transform), radius, if (transform.reflects) -slope else slope)

    // A cone about the axis turned round is the same cone, growing the other way along its z.
    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Cone &&
        abs(slope - (if ((frame.z dot other.frame.z) < 0.0) -other.slope else other.slope)) <= tolerance.angular &&
        (frame.z cross other.frame.z).length <= tolerance.angular &&
        ((other.frame.origin - frame.origin) cross frame.z).length <= tolerance.linear &&
        abs(other.signedDistance(at)) <= tolerance.linear &&
        abs(signedDistance(at)) <= tolerance.linear
}

/**
 * A point a surface closes to whatever its u, and the v it has there. Where the surface lies to one side of that v
 * only, the point ends it: [highest] where it lies below, as a cone that narrows as v grows, false where above; null
 * where it goes on either side, as a torus as wide as its tube does through its middle.
 */
internal class Closing(val level: Double, val point: Vec3, val highest: Boolean? = null)

/** The points the surface closes to that end it, as a cone's apex and a sphere's poles: a face's parameters stop there. */
internal fun Surface.ends(): List<Closing> = closings().filter { it.highest != null }

/**
 * A loop reaching the tip of a B-spline follows the collapsed row, including when the patch spans only part of a turn.
 */
internal fun Surface.endsDrawn(): List<Closing> = ends().ifEmpty {
    if (this is Torus && major < 0.0) {
        return@ifEmpty closings().map { Closing(it.level, it.point, ((it.point - frame.origin) dot frame.z) > 0.0) }
    }
    val patch = this as? BSplineSurface ?: return@ifEmpty emptyList()
    listOf(false to patch.spanV.start, true to patch.spanV.endInclusive).mapNotNull { (top, level) ->
        val row = patch.net.map { if (top) it.last() else it.first() }
        val clamped = (if (top) patch.knotsV.last() else patch.knotsV.first()) == level
        Closing(level, row.first(), top).takeIf { clamped && row.all { it.distanceTo(row.first()) <= Tolerance.DEFAULT.linear } }
    }
}

/**
 * Where the surface closes to one point whatever its u: a cone's apex, the point a torus as wide as its tube closes to
 * at its middle, and a sphere's two poles. A face with a corner there has no edge along that side of its parameters,
 * so what measures or meshes it over them takes the side as given here. None for a surface that closes nowhere.
 */
internal fun Surface.closings(): List<Closing> = when (this) {
    is Cone -> if (slope == 0.0) emptyList() else (-radius / slope).let { listOf(Closing(it, frame.origin + frame.z * it, slope < 0.0)) }
    is Torus -> when {
        abs(major - minor) <= Tolerance.DEFAULT.linear -> listOf(Closing(wrapped(PI, seam, TWO_PI), frame.origin))
        // A tube wider than the axis is far passes through the axis twice, where its width round the axis is nothing.
        minor > major -> acos(-major / minor).let { angle ->
            listOf(angle, -angle).map { v -> Closing(wrapped(v, seam, TWO_PI), frame.origin + frame.z * (minor * sin(v))) }
        }
        else -> emptyList()
    }
    is Sphere -> listOf(-1.0, 1.0).map { Closing(it * PI / 2, frame.origin + frame.z * (it * radius), it > 0.0) }
    else -> emptyList()
}

/** The points of [closings] the surface bends without bound at: a cone's apex, not a sphere's poles. */
internal fun Surface.pointsBentWithoutBound(): List<Vec3> =
    closings().map { it.point }.filter { curvatureBound(it, 0.0) == Double.POSITIVE_INFINITY }

/**
 * How far u runs along the side of a surface's parameters where it closes to a point, between the u at which a loop
 * comes to the point, [from], and the u at which it leaves, [to]. The loop has its face on its left seen from outside,
 * so u rises along the side where the face's parameters lie above it and its normal is the surface's, or where neither
 * is so ([rising]), and falls otherwise. A loop that leaves the way it came runs once round.
 */
internal fun closedSideSweep(from: Double, to: Double, rising: Boolean, period: Double): Double {
    val ahead = wrapped(if (rising) to - from else from - to, Tolerance.DEFAULT.angular, period)
    return if (rising) ahead else -ahead
}

/**
 * Whether a curve is met with the surface, or a point's distance from it found, by a search: so for a pipe, a ruled
 * surface, a B-spline surface and its offset, where a plane, cylinder, sphere, torus or cone answers by a formula, thousands of
 * times sooner.
 */
internal val Surface.isSearched: Boolean
    get() = when (this) {
        is Plane, is Cylinder, is Sphere, is Torus, is Cone -> false
        is Pipe, is Ruled, is BSplineSurface, is OffsetSurface -> true
    }
