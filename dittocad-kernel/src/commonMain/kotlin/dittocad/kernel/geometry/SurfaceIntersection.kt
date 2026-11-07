package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** How two surfaces meet. */
sealed interface SurfaceIntersection {
    /** The surfaces are the same point set. */
    data object Coincident : SurfaceIntersection

    /** The curves the surfaces share, empty when they do not meet, and the points where those curves cross each other. */
    data class Curves(val curves: List<Curve>, val crossings: List<Vec3> = emptyList()) : SurfaceIntersection

    /** A surface pair the kernel cannot intersect yet; [reason] names what is missing. */
    data class Unsupported(val reason: String) : SurfaceIntersection
}

private val NO_CURVES = SurfaceIntersection.Curves(emptyList())

/** The analytic intersection of two surfaces. */
fun intersect(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection = when {
    b is Plane && a !is Plane -> intersect(b, a, tolerance)
    a is Plane -> withPlane(a, b, tolerance)
    a is Cylinder && b is Cylinder -> cylinderCylinder(a, b, tolerance)
    a is Sphere && b is Sphere -> sphereSphere(a, b, tolerance)
    a is Sphere && b is Cylinder -> cylinderSphere(b, a, tolerance)
    a is Cylinder && b is Sphere -> cylinderSphere(a, b, tolerance)
    else -> SurfaceIntersection.Unsupported("no intersection for ${a::class.simpleName} and ${b::class.simpleName}")
}

private fun withPlane(plane: Plane, other: Surface, tolerance: Tolerance): SurfaceIntersection = when (other) {
    is Plane -> planePlane(plane, other, tolerance)
    is Cylinder -> planeCylinder(plane, other, tolerance)
    is Sphere -> planeSphere(plane, other, tolerance)
    is Torus -> planeTorus(plane, other, tolerance)
    is Cone -> planeCone(plane, other, tolerance)
}

/** A circle, a touching point (no curve) or nothing, where a plane is [distance] from a sphere's centre. */
private fun planeSphere(plane: Plane, sphere: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val distance = plane.signedDistance(sphere.frame.origin)
    val gap = abs(distance) - sphere.radius
    if (gap >= -tolerance.linear) return NO_CURVES
    val centre = sphere.frame.origin - plane.frame.z * distance
    val radius = sqrt(sphere.radius * sphere.radius - distance * distance)
    return SurfaceIntersection.Curves(listOf(Circle(Frame.fromZ(centre, plane.frame.z), radius)))
}

private fun sphereSphere(a: Sphere, b: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val between = b.frame.origin - a.frame.origin
    val apart = between.length
    if (apart <= tolerance.linear) {
        return if (abs(a.radius - b.radius) <= tolerance.linear) SurfaceIntersection.Coincident else NO_CURVES
    }
    val touchingOrApart = apart >= a.radius + b.radius - tolerance.linear || apart <= abs(a.radius - b.radius) + tolerance.linear
    if (touchingOrApart) return NO_CURVES
    val along = (apart * apart + a.radius * a.radius - b.radius * b.radius) / (2.0 * apart)
    val axis = between / apart
    val circle = Circle(Frame.fromZ(a.frame.origin + axis * along, axis), sqrt(a.radius * a.radius - along * along))
    return SurfaceIntersection.Curves(listOf(circle))
}

/** Circles where a cylinder's axis passes through a sphere's centre; any other placement meets in a space curve not built yet. */
private fun cylinderSphere(cylinder: Cylinder, sphere: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val axis = cylinder.frame.z
    val offset = sphere.frame.origin - cylinder.frame.origin
    val foot = cylinder.frame.origin + axis * (offset dot axis)
    if (foot.distanceTo(sphere.frame.origin) > tolerance.linear) {
        return SurfaceIntersection.Unsupported("a sphere and a cylinder whose axis misses its centre meet in a general space curve")
    }
    val excess = sphere.radius - cylinder.radius
    val circle = { height: Double ->
        Circle(Frame(sphere.frame.origin + axis * height, cylinder.frame.x, cylinder.frame.y), cylinder.radius)
    }
    return when {
        excess < -tolerance.linear -> NO_CURVES
        excess <= tolerance.linear -> SurfaceIntersection.Curves(listOf(circle(0.0)))
        else -> {
            val height = sqrt(sphere.radius * sphere.radius - cylinder.radius * cylinder.radius)
            SurfaceIntersection.Curves(listOf(circle(-height), circle(height)))
        }
    }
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
    if ((axis cross b.frame.z).length > tolerance.angular) return crossedCylinders(a, b, tolerance)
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

/** Crossed cylinders of one radius whose axes meet mirror each other in both bisecting planes, so meet in two crossing ellipses. */
private fun crossedCylinders(a: Cylinder, b: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val normal = a.frame.z cross b.frame.z
    val skew = ((b.frame.origin - a.frame.origin) dot normal) / normal.length
    if (abs(skew) > tolerance.linear || abs(a.radius - b.radius) > tolerance.linear) {
        return SurfaceIntersection.Unsupported(
            "cylinders whose axes are not parallel meet in a general space curve unless the axes meet and the radii are equal",
        )
    }
    val meeting = axesMeeting(a, b)
    val ellipses = listOf(a.frame.z - b.frame.z, a.frame.z + b.frame.z).flatMap { bisector ->
        (planeCylinder(Plane(Frame.fromZ(meeting, bisector)), a, tolerance) as? SurfaceIntersection.Curves)?.curves.orEmpty()
    }
    val across = (a.frame.z cross b.frame.z).normalized() * a.radius
    return SurfaceIntersection.Curves(ellipses, listOf(meeting + across, meeting - across))
}

/** The point where the axes of two cylinders meet; they must meet. */
private fun axesMeeting(a: Cylinder, b: Cylinder): Vec3 {
    val normal = a.frame.z cross b.frame.z
    val along = (((b.frame.origin - a.frame.origin) cross b.frame.z) dot normal) / (normal dot normal)
    return a.frame.origin + a.frame.z * along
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

/** A plane square to a torus's axis cuts it in up to two circles, one where it touches; other planes in a curve not built yet. */
private fun planeTorus(plane: Plane, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    if ((plane.frame.z cross torus.frame.z).length > tolerance.angular) {
        return SurfaceIntersection.Unsupported("a plane not square to a torus's axis cuts it in a curve the kernel cannot represent yet")
    }
    val height = (plane.frame.origin - torus.frame.origin) dot torus.frame.z
    val gap = abs(height) - torus.minor
    val circle = { radius: Double -> Circle(Frame(torus.frame.origin + torus.frame.z * height, torus.frame.x, torus.frame.y), radius) }
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> SurfaceIntersection.Curves(listOf(circle(torus.major)))
        else -> {
            val half = sqrt(torus.minor * torus.minor - height * height)
            SurfaceIntersection.Curves(listOf(torus.major - half, torus.major + half).filter { it > tolerance.linear }.map(circle))
        }
    }
}

/** A plane square to a cone's axis cuts it in a circle; other planes in a conic not built yet. */
private fun planeCone(plane: Plane, cone: Cone, tolerance: Tolerance): SurfaceIntersection {
    if ((plane.frame.z cross cone.frame.z).length > tolerance.angular) {
        return SurfaceIntersection.Unsupported("a plane not square to a cone's axis cuts it in a conic the kernel does not build yet")
    }
    val height = (plane.frame.origin - cone.frame.origin) dot cone.frame.z
    val radius = cone.radius + cone.slope * height
    if (radius <= tolerance.linear) return NO_CURVES
    return SurfaceIntersection.Curves(listOf(Circle(Frame(cone.frame.origin + cone.frame.z * height, cone.frame.x, cone.frame.y), radius)))
}
