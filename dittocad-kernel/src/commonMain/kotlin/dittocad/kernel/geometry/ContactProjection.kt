package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot

// A plane projects the axis for analytic spines; a cylinder keeps height; a cone keeps meridian lines and coaxial circles.
internal class ContactProjection(private val wall: Surface, private val spine: Curve, private val from: Double, private val to: Double) {
    private val traced = (spine as? TouchingBranch)?.let { TracedContact.of(it, wall, from, to) }

    val speed: Double? get() = traced?.speed

    fun turns(axis: Vec3): List<Double>? = traced?.turns(axis)

    fun along(axis: Vec3): List<Double>? = when (spine) {
        is TouchingBranch -> traced?.along(axis)
        else -> when (wall) {
            is Plane -> if (exactPlaneSpine(spine)) onPlane(wall, axis) else null
            is Cone -> onCone(wall, axis)
            is Cylinder -> if (spine is Circle || spine is Ellipse || spine is Line) onCylinder(wall, axis) else null
            else -> null
        }
    }

    private fun exactPlaneSpine(curve: Curve): Boolean = when (curve) {
        is Line, is Circle, is Ellipse, is Parabola -> true
        is BSplineCurve, is ConicalSpiral, is EasedSpine, is IntersectionCurve, is ContactCurve -> false
        is TouchingBranch, is TorusSection, is MitreSeam, is TubeSeam, is NormalFoot, is ChordSide, is SectionAcross -> false
    }

    private fun onPlane(wall: Plane, axis: Vec3): List<Double> {
        val normal = wall.frame.z
        val along = normal cross (axis cross normal)
        return if (along.length == 0.0) emptyList() else spine.outermost(listOf(along.normalized()), from, to)
    }

    private fun onCone(wall: Cone, axis: Vec3): List<Double>? {
        if (straightOnCone(wall, spine, from, to)) return emptyList()
        val circle = (spine as? Circle)?.takeIf { isCoaxial(wall, it) } ?: return null
        val along = wall.frame.z cross (axis cross wall.frame.z)
        return if (along.length == 0.0) emptyList() else circle.outermost(listOf(along.normalized()), from, to)
    }

    private fun isCoaxial(wall: Cone, circle: Circle): Boolean {
        val precision = Tolerance.DEFAULT.linear * Tolerance.DEFAULT.angular
        val tilt = (circle.frame.z cross wall.frame.z).length
        val offAxis = ((circle.frame.origin - wall.frame.origin) cross wall.frame.z).length
        return tilt * (1.0 + circle.radius) <= precision && offAxis <= precision * minOf(1.0, circle.radius)
    }

    private fun onCylinder(wall: Cylinder, axis: Vec3): List<Double>? = when {
        (axis cross wall.frame.z).length == 0.0 -> spine.outermost(listOf(axis), from, to)
        (axis dot wall.frame.z) != 0.0 -> null
        spine is Circle -> radialStops(wall, Ellipse(spine.frame, spine.radius, spine.radius), axis)
        spine is Ellipse -> radialStops(wall, spine, axis)
        else -> null
    }

    // For projected radius q the slope vanishes when q is parallel to the measuring axis or q cross q' is zero.
    private fun radialStops(wall: Cylinder, path: Ellipse, axis: Vec3): List<Double>? {
        val z = wall.frame.z
        val centre = path.frame.origin - wall.frame.origin
        val offset = (centre cross z).length
        val inner = minOf(path.major, path.minor) * abs(z dot path.frame.z)
        if (offset >= inner && offset <= maxOf(path.major, path.minor)) return null
        val u = path.frame.x * path.major
        val v = path.frame.y * path.minor
        fun cross(a: Vec3, b: Vec3) = (a cross b) dot z
        val aligned = angles(cross(centre, axis), cross(u, axis), cross(v, axis))
        val turning = angles(cross(u, v), cross(centre, v), cross(u, centre))
        return (aligned + turning).map { wrapped(it, from, TWO_PI) }.filter { it > from && it < to }
    }

    private fun angles(constant: Double, cosine: Double, sine: Double): List<Double> {
        val length = hypot(cosine, sine)
        if (length == 0.0 || abs(constant) > length) return emptyList()
        val phase = atan2(sine, cosine)
        val half = acos(-constant / length)
        return listOf(phase + half, phase - half)
    }
}
