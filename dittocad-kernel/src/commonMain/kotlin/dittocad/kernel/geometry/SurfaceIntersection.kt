package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** How two surfaces meet. */
sealed interface SurfaceIntersection {
    /** The surfaces are the same point set. */
    data object Coincident : SurfaceIntersection

    /** The curves the surfaces share; empty when they do not meet. */
    data class Curves(val curves: List<Curve>) : SurfaceIntersection

    /** A surface pair the kernel cannot intersect yet; [reason] names what is missing. */
    data class Unsupported(val reason: String) : SurfaceIntersection
}

private val NO_CURVES = SurfaceIntersection.Curves(emptyList())

/** The analytic intersection of two surfaces. */
fun intersect(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection = when {
    a is Plane && b is Plane -> planePlane(a, b, tolerance)
    a is Plane && b is Cylinder -> planeCylinder(a, b, tolerance)
    a is Cylinder && b is Plane -> planeCylinder(b, a, tolerance)
    a is Cylinder && b is Cylinder -> cylinderCylinder(a, b, tolerance)
    else -> SurfaceIntersection.Unsupported("no intersection for ${a::class.simpleName} and ${b::class.simpleName}")
}

private fun planePlane(a: Plane, b: Plane, tolerance: Tolerance): SurfaceIntersection {
    val direction = a.frame.z cross b.frame.z
    val sine = direction.length
    if (sine <= tolerance.angular) {
        val apart = abs(b.signedDistance(a.frame.origin))
        return if (apart <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES
    }
    val unit = direction / sine
    val aOffset = a.frame.origin dot a.frame.z
    val bOffset = b.frame.origin dot b.frame.z
    val origin = (((b.frame.z * aOffset) - (a.frame.z * bOffset)) cross direction) / (sine * sine)
    return SurfaceIntersection.Curves(listOf(Line(origin, unit)))
}

private fun planeCylinder(plane: Plane, cylinder: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val normal = plane.frame.z
    val axis = cylinder.frame.z
    val alignment = axis dot normal
    val across = axis cross normal
    return when {
        across.length <= tolerance.angular -> {
            val centre = cylinder.frame.origin + axis * (-plane.signedDistance(cylinder.frame.origin) / alignment)
            val frame = Frame(centre, cylinder.frame.x, cylinder.frame.y)
            SurfaceIntersection.Curves(listOf(Circle(frame, cylinder.radius)))
        }

        abs(alignment) <= tolerance.angular -> parallelPlaneCylinder(plane, cylinder, tolerance)

        else -> {
            val centre = cylinder.frame.origin + axis * (-plane.signedDistance(cylinder.frame.origin) / alignment)
            val majorDirection = (axis - normal * alignment).normalized()
            val frame = Frame(centre, majorDirection, normal cross majorDirection)
            SurfaceIntersection.Curves(listOf(Ellipse(frame, cylinder.radius / abs(alignment), cylinder.radius)))
        }
    }
}

private fun parallelPlaneCylinder(plane: Plane, cylinder: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val axis = cylinder.frame.z
    val distance = plane.signedDistance(cylinder.frame.origin)
    val foot = cylinder.frame.origin - plane.frame.z * distance
    val apart = abs(distance) - cylinder.radius
    if (apart > tolerance.linear) return NO_CURVES
    if (apart >= -tolerance.linear) return SurfaceIntersection.Curves(listOf(Line(foot, axis)))
    val half = sqrt(cylinder.radius * cylinder.radius - distance * distance)
    val sideways = (axis cross plane.frame.z).normalized()
    return SurfaceIntersection.Curves(listOf(Line(foot + sideways * half, axis), Line(foot - sideways * half, axis)))
}

private fun cylinderCylinder(a: Cylinder, b: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val axis = a.frame.z
    if ((axis cross b.frame.z).length > tolerance.angular) {
        return SurfaceIntersection.Unsupported("cylinders whose axes are not parallel meet in a general space curve")
    }
    val offset = b.frame.origin - a.frame.origin
    val across = offset - axis * (offset dot axis)
    val apart = across.length
    val sum = a.radius + b.radius
    val difference = abs(a.radius - b.radius)
    return when {
        apart <= tolerance.linear ->
            if (difference <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES

        apart > sum + tolerance.linear || apart < difference - tolerance.linear -> NO_CURVES

        else -> SurfaceIntersection.Curves(parallelCylinderLines(a, b, across, tolerance))
    }
}

private fun parallelCylinderLines(a: Cylinder, b: Cylinder, across: Vec3, tolerance: Tolerance): List<Line> {
    val axis = a.frame.z
    val apart = across.length
    val toward = across / apart
    val along = (apart * apart + a.radius * a.radius - b.radius * b.radius) / (2.0 * apart)
    val squared = a.radius * a.radius - along * along
    val foot = a.frame.origin + toward * along
    val tangent = squared <= tolerance.linear * tolerance.linear
    if (tangent) return listOf(Line(foot, axis))
    val half = sqrt(squared)
    val sideways = axis cross toward
    return listOf(Line(foot + sideways * half, axis), Line(foot - sideways * half, axis))
}
