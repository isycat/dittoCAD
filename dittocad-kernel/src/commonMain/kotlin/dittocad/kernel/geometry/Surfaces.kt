package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** An unbounded analytic surface with a natural normal. Faces bound one and say which side is out. */
sealed interface Surface {
    /** The span of u after which the surface repeats, or null. */
    val periodU: Double?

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
 * A path across a surface, cut out by a plane: points of the surface on the plane, and on the right side of it where
 * the plane meets the surface twice, make the path, and [height] measures along it.
 */
class Scan(
    private val planePoint: Vec3,
    private val planeNormal: Vec3,
    private val along: Vec3,
    private val side: Vec3?,
    private val surfacePoint: (Double) -> Vec3,
) {
    /** The signed distance of [p] from the plane. Curves crossing the path change its sign. */
    fun offset(p: Vec3): Double = (p - planePoint) dot planeNormal

    val normal: Vec3 get() = planeNormal

    /** Whether [p], on the plane, lies on the path rather than across the surface from it. */
    fun accepts(p: Vec3): Boolean = side == null || ((p - planePoint) dot side) > 0.0

    fun height(p: Vec3): Double = (p - planePoint) dot along

    fun pointAt(height: Double): Vec3 = surfacePoint(height)
}

/** A plane through [frame]'s origin, with [frame]'s z axis as natural normal and x and y as u and v. */
data class Plane(val frame: Frame) : Surface {
    override val periodU: Double? get() = null

    override fun point(uv: Vec2): Vec3 = frame.origin + frame.x * uv.x + frame.y * uv.y

    override fun normal(uv: Vec2): Vec3 = frame.z

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        return Vec2(offset dot frame.x, offset dot frame.y)
    }

    override fun signedDistance(p: Vec3): Double = (p - frame.origin) dot frame.z

    override fun uRate(uv: Vec2, tangent: Vec3): Double = tangent dot frame.x

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = frame.x to frame.y

    override fun scan(level: Double): Scan {
        val start = frame.origin + frame.y * level
        return Scan(start, frame.y, frame.x, null) { height -> start + frame.x * height }
    }

    override fun scanLevel(uv: Vec2): Double = uv.y

    override fun transformed(transform: Transform) = Plane(frame.transformed(transform))

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other is Plane &&
        (frame.z cross other.frame.z).length <= tolerance.angular &&
        abs(other.signedDistance(at)) <= tolerance.linear &&
        abs(signedDistance(at)) <= tolerance.linear
}

/** A cylinder of [radius] around [frame]'s z axis; u is the angle from x, v the height, the natural normal outward. */
data class Cylinder(val frame: Frame, val radius: Double) : Surface {
    override val periodU: Double get() = TWO_PI

    private fun radial(u: Double): Vec3 = frame.x * cos(u) + frame.y * sin(u)

    private fun circumferential(u: Double): Vec3 = frame.y * cos(u) - frame.x * sin(u)

    override fun point(uv: Vec2): Vec3 = frame.origin + radial(uv.x) * radius + frame.z * uv.y

    override fun normal(uv: Vec2): Vec3 = radial(uv.x)

    override fun parameters(p: Vec3): Vec2 {
        val offset = p - frame.origin
        return Vec2(wrapped(atan2(offset dot frame.y, offset dot frame.x), 0.0, TWO_PI), offset dot frame.z)
    }

    override fun signedDistance(p: Vec3): Double {
        val offset = p - frame.origin
        val height = offset dot frame.z
        return (offset - frame.z * height).length - radius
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
        abs(other.signedDistance(at)) <= tolerance.linear &&
        abs(signedDistance(at)) <= tolerance.linear
}
