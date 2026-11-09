package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** How two surfaces meet. */
sealed interface SurfaceIntersection {
    /** The surfaces are the same point set. */
    data object Coincident : SurfaceIntersection

    /**
     * The curves the surfaces share, empty when they do not meet, and the points where those curves cross each other.
     * [touching] are those of [curves] along which the surfaces touch without crossing, so on neither does the curve part
     * one side of the other surface from the other.
     */
    data class Curves(val curves: List<Curve>, val crossings: List<Vec3> = emptyList(), val touching: List<Curve> = emptyList()) :
        SurfaceIntersection

    /** A surface pair the kernel cannot intersect yet; [reason] names what is missing. */
    data class Unsupported(val reason: String) : SurfaceIntersection
}

private val NO_CURVES = SurfaceIntersection.Curves(emptyList())

/** The one curve along which two surfaces touch without crossing. */
private fun touchingAlong(curve: Curve) = SurfaceIntersection.Curves(listOf(curve), touching = listOf(curve))

/**
 * The intersection of two surfaces: in closed form where one exists, otherwise as traced branches, found within
 * [region], the box where the curves are wanted.
 */
fun intersect(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb? = null): SurfaceIntersection = when {
    b is Plane && a !is Plane -> intersect(b, a, tolerance, region)
    a is Plane -> withPlane(a, b, tolerance, region)
    a is Cylinder && b is Cylinder -> cylinderCylinder(a, b, tolerance)
    a is Sphere && b is Sphere -> sphereSphere(a, b, tolerance)
    a is Sphere && b is Cylinder -> cylinderSphere(b, a, tolerance)
    a is Cylinder && b is Sphere -> cylinderSphere(a, b, tolerance)
    else -> traced(a, b, tolerance, region)
}

/** Branches traced within [region], for a pair with no closed form. */
private fun traced(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?): SurfaceIntersection = when {
    region == null -> SurfaceIntersection.Unsupported("a curve with no closed form is traced only within the region where it is wanted")
    a.coincidesWith(b, tolerance, region.center) -> SurfaceIntersection.Coincident
    else -> intersectionOrGap { tracedBranches(a, b, region) }
}

/** The curves [find] gives, or the gap it ran into, such as a point where the surfaces osculate. */
private fun intersectionOrGap(find: () -> SurfaceIntersection.Curves): SurfaceIntersection = when (val found = outcomeOf(find)) {
    is Outcome.Done -> found.value
    is Outcome.Failed -> SurfaceIntersection.Unsupported(found.failure.message)
}

private fun withPlane(plane: Plane, other: Surface, tolerance: Tolerance, region: Aabb?): SurfaceIntersection = when (other) {
    is Plane -> planePlane(plane, other, tolerance)
    is Cylinder -> planeCylinder(plane, other, tolerance)
    is Sphere -> planeSphere(plane, other, tolerance)
    is Torus -> if (square(
            plane,
            other.frame.z,
            tolerance,
        )
    ) {
        planeTorus(plane, other, tolerance)
    } else {
        traced(plane, other, tolerance, region)
    }
    is Cone -> if (square(plane, other.frame.z, tolerance)) planeCone(plane, other, tolerance) else traced(plane, other, tolerance, region)
    is Pipe, is Ruled, is SetbackPatch -> traced(plane, other, tolerance, region)
}

/** Whether the plane is square to [axis]. */
private fun square(plane: Plane, axis: Vec3, tolerance: Tolerance) = (plane.frame.z cross axis).length <= tolerance.angular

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

/** Circles where a cylinder's axis passes through a sphere's centre; elsewhere the branches along the cylinder's lines. */
private fun cylinderSphere(cylinder: Cylinder, sphere: Sphere, tolerance: Tolerance): SurfaceIntersection {
    val axis = cylinder.frame.z
    val offset = sphere.frame.origin - cylinder.frame.origin
    val foot = cylinder.frame.origin + axis * (offset dot axis)
    if (foot.distanceTo(sphere.frame.origin) > tolerance.linear) {
        return intersectionOrGap { rulingBranches(cylinder, sphere, sphere.quadric(cylinder.frame.origin)) }
    }
    val excess = sphere.radius - cylinder.radius
    val circle = { height: Double ->
        Circle(Frame(sphere.frame.origin + axis * height, cylinder.frame.x, cylinder.frame.y), cylinder.radius)
    }
    return when {
        excess < -tolerance.linear -> NO_CURVES
        excess <= tolerance.linear -> touchingAlong(circle(0.0))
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
    if (apart >= -tolerance.linear) return touchingAlong(Line(foot, axis))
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

        else -> parallelCylinderLines(a, b, across, tolerance).let { lines ->
            if (lines.size == 1) touchingAlong(lines.single()) else SurfaceIntersection.Curves(lines)
        }
    }
}

/**
 * Crossed cylinders of one radius whose axes meet mirror each other in both bisecting planes, so meet in two crossing
 * ellipses; any others meet in the branches along the first cylinder's lines.
 */
private fun crossedCylinders(a: Cylinder, b: Cylinder, tolerance: Tolerance): SurfaceIntersection {
    val normal = a.frame.z cross b.frame.z
    val skew = ((b.frame.origin - a.frame.origin) dot normal) / normal.length
    if (abs(skew) > tolerance.linear || abs(a.radius - b.radius) > tolerance.linear) {
        return intersectionOrGap { rulingBranches(a, b, b.quadric(a.frame.origin)) }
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

/** A plane square to a torus's axis cuts it in up to two circles, one where it touches. */
private fun planeTorus(plane: Plane, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    val height = (plane.frame.origin - torus.frame.origin) dot torus.frame.z
    val gap = abs(height) - torus.minor
    val circle = { radius: Double -> Circle(Frame(torus.frame.origin + torus.frame.z * height, torus.frame.x, torus.frame.y), radius) }
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> touchingAlong(circle(torus.major))
        else -> {
            val half = sqrt(torus.minor * torus.minor - height * height)
            SurfaceIntersection.Curves(listOf(torus.major - half, torus.major + half).filter { it > tolerance.linear }.map(circle))
        }
    }
}

/** A plane square to a cone's axis cuts it in a circle. */
private fun planeCone(plane: Plane, cone: Cone, tolerance: Tolerance): SurfaceIntersection {
    val height = (plane.frame.origin - cone.frame.origin) dot cone.frame.z
    val radius = cone.radius + cone.slope * height
    if (radius <= tolerance.linear) return NO_CURVES
    return SurfaceIntersection.Curves(listOf(Circle(Frame(cone.frame.origin + cone.frame.z * height, cone.frame.x, cone.frame.y), radius)))
}
