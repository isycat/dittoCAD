package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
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
    a is Cylinder && b is Torus && sharesAxis(a, b, tolerance) -> cylinderTorus(a, b, tolerance)
    a is Torus && b is Cylinder && sharesAxis(b, a, tolerance) -> cylinderTorus(b, a, tolerance)
    a is Torus && b is Torus && sharesAxis(a, b, tolerance) && !a.coincidesWith(b, tolerance, a.frame.origin) -> torusTorus(a, b, tolerance)
    else -> traced(a, b, tolerance, region)
}

/** Branches traced within [region], for a pair with no closed form. */
private fun traced(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?): SurfaceIntersection = when {
    region == null -> SurfaceIntersection.Unsupported("a curve with no closed form is traced only within the region where it is wanted")
    a.coincidesWith(b, tolerance, region.center) -> SurfaceIntersection.Coincident
    else -> intersectionOrGap { tracedBySmoothPieces(a, b, tolerance, region) }
}

/**
 * The branches of each smooth piece of [a] with each of [b]. A B-spline surface with a crease is traced piece by piece:
 * along a crease it has two normals, and no curve is followed across one. Each piece's curve runs on past the crease,
 * off the surface, along the piece's own slope there; the points where the creases meet the other surface are given
 * as crossings, so a curve is parted there and only its stretch on the surface is kept. Each pair of pieces is traced
 * where both reach ([sharedReach]).
 */
private fun tracedBySmoothPieces(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb): SurfaceIntersection.Curves {
    val (inA, inB) = smoothPieces(a) to smoothPieces(b)
    if (inA.size == 1 && inB.size == 1) return tracedBranches(a, b, region)
    val found = inA.flatMap { pieceOfA ->
        inB.mapNotNull { pieceOfB -> sharedReach(region, pieceOfA, pieceOfB)?.let { tracedBranches(pieceOfA, pieceOfB, it) } }
    }
    val atCreases = creasePoints(a, b, tolerance) + creasePoints(b, a, tolerance)
    return SurfaceIntersection.Curves(
        found.flatMap { it.curves },
        found.flatMap { it.crossings } + atCreases.filter { region.contains(it, tolerance.linear) },
        found.flatMap { it.touching },
    )
}

/**
 * The part of [region] a curve of the pieces [a] and [b] is sought in: where both reach, each as far as its control
 * points and as far past them as a curve is followed past a border of the region; null where they reach none of it
 * together. A piece's curve runs on past a crease no further than its own size allows, and a piece far from the region
 * is asked nothing.
 */
private fun sharedReach(region: Aabb, a: Surface, b: Surface): Aabb? {
    val past = (region.size.length * PAST_BORDER).let { Vec3(it, it, it) }
    val reach = listOf(a, b).mapNotNull { (it as? BSplineSurface)?.hull }.fold(region) { within, hull ->
        within.intersection(Aabb(hull.min - past, hull.max + past))
    }
    return reach.takeIf { it.size.x > 0.0 && it.size.y > 0.0 && it.size.z > 0.0 }
}

private fun smoothPieces(surface: Surface): List<Surface> = (surface as? BSplineSurface)?.smoothPieces ?: listOf(surface)

/** Where the creases of [creased] meet [other]. */
private fun creasePoints(creased: Surface, other: Surface, tolerance: Tolerance): List<Vec3> =
    (creased as? BSplineSurface)?.creaseCurves.orEmpty().flatMap { crease ->
        curveSurfaceContact(crease, crease.from, crease.to, other, tolerance).parameters.map(crease::point)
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
    is Torus -> when {
        square(plane, other.frame.z, tolerance) -> planeTorus(plane, other, tolerance)
        holdsAxis(plane, other.frame, tolerance) -> torusAcross(plane, other)
        else -> traced(plane, other, tolerance, region)
    }
    is Cone -> when {
        square(plane, other.frame.z, tolerance) -> planeCone(plane, other, tolerance)
        throughApex(plane, other, tolerance) -> apexLines(plane, other, tolerance)
        else -> traced(plane, other, tolerance, region)
    }
    is Pipe, is Ruled, is SetbackPatch, is BSplineSurface -> traced(plane, other, tolerance, region)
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
        return intersectionOrGap { rulingBranches(cylinder, sphere, sphere::quadric, tolerance) }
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
        return intersectionOrGap { rulingBranches(a, b, b::quadric, tolerance) }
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

/** Whether [plane] holds the z axis of [frame], a surface of revolution's. */
private fun holdsAxis(plane: Plane, frame: Frame, tolerance: Tolerance): Boolean =
    abs(plane.frame.z dot frame.z) <= tolerance.angular && abs(plane.signedDistance(frame.origin)) <= tolerance.linear

/** Whether [plane] passes through [cone]'s apex. */
private fun throughApex(plane: Plane, cone: Cone, tolerance: Tolerance): Boolean =
    cone.closings().any { abs(plane.signedDistance(it.point)) <= tolerance.linear }

/**
 * A plane through a cone's apex cuts it in none, one or two of its lines, which meet at the apex: exact, where a traced
 * curve cannot pass the apex. A line of the cone runs from the apex along `z + slope·(x cos u + y sin u)`, which lies in
 * the plane where `n·z + slope·(n·x cos u + n·y sin u)` is nothing. A plane that holds the axis cuts two lines either
 * side of it; one that only touches the cone along a line, as a flat chamfer beside a cone's, touches along that line.
 */
private fun apexLines(plane: Plane, cone: Cone, tolerance: Tolerance): SurfaceIntersection {
    val apex = cone.closings().single().point
    val normal = plane.frame.z
    val (x, y, z) = Triple(normal dot cone.frame.x, normal dot cone.frame.y, normal dot cone.frame.z)
    val across = hypot(x, y)
    val cosine = -z / (cone.slope * across)
    val line = { u: Double ->
        Line(apex, (cone.frame.z + (cone.frame.x * cos(u) + cone.frame.y * sin(u)) * cone.slope).normalized())
    }
    val facing = atan2(y, x)
    return when {
        abs(cosine) > 1.0 + tolerance.angular -> NO_CURVES
        // The line it touches along faces the plane exactly, or away from it: an arc cosine of a cosine that is one but
        // for rounding places it only to the square root of that rounding, a ten-millionth of a turn off.
        abs(cosine) >= 1.0 - tolerance.angular -> touchingAlong(line(if (cosine > 0.0) facing else facing + PI))
        else -> SurfaceIntersection.Curves(listOf(1.0, -1.0).map { line(facing + it * acos(cosine)) })
    }
}

/**
 * A plane that holds a torus's axis cuts it in its tube's own circles, one either side of the axis: exact, where a
 * traced curve lies a ten-millionth of a millimetre off the circle an edge there already runs on.
 */
private fun torusAcross(plane: Plane, torus: Torus): SurfaceIntersection {
    val out = (torus.frame.z cross plane.frame.z).normalized()
    return SurfaceIntersection.Curves(
        listOf(out, -out).map { side -> Circle(Frame(torus.frame.origin + side * torus.major, side, torus.frame.z), torus.minor) },
    )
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

private fun sharesAxis(cylinder: Cylinder, torus: Torus, tolerance: Tolerance): Boolean =
    (cylinder.frame.z cross torus.frame.z).length <= tolerance.angular &&
        ((torus.frame.origin - cylinder.frame.origin) cross cylinder.frame.z).length <= tolerance.linear

/** A cylinder round a torus's axis cuts its tube in up to two circles, one where it touches, as a fillet round a hole's rim does. */
private fun cylinderTorus(cylinder: Cylinder, torus: Torus, tolerance: Tolerance): SurfaceIntersection {
    val reach = cylinder.radius - torus.major
    val gap = abs(reach) - torus.minor
    val circle = { height: Double ->
        Circle(Frame(torus.frame.origin + torus.frame.z * height, torus.frame.x, torus.frame.y), cylinder.radius)
    }
    return when {
        gap > tolerance.linear -> NO_CURVES
        gap >= -tolerance.linear -> touchingAlong(circle(0.0))
        else -> sqrt(torus.minor * torus.minor - reach * reach).let { SurfaceIntersection.Curves(listOf(circle(-it), circle(it))) }
    }
}

private fun sharesAxis(a: Torus, b: Torus, tolerance: Tolerance): Boolean = (a.frame.z cross b.frame.z).length <= tolerance.angular &&
    ((b.frame.origin - a.frame.origin) cross a.frame.z).length <= tolerance.linear

/**
 * Two tori round one axis meet in circles round it: in a plane through the axis their tubes are two circles, which
 * cross at up to two points or touch at one, as the fillets round the two rims of a disc do where they meet.
 */
private fun torusTorus(a: Torus, b: Torus, tolerance: Tolerance): SurfaceIntersection {
    val up = (b.frame.origin - a.frame.origin) dot a.frame.z
    val between = Vec2(b.major - a.major, up)
    val apart = between.length
    val circle = { at: Vec2 -> Circle(Frame(a.frame.origin + a.frame.z * at.y, a.frame.x, a.frame.y), a.major + at.x) }
    val outside = apart - (a.minor + b.minor)
    val inside = abs(a.minor - b.minor) - apart
    return when {
        outside > tolerance.linear || inside > tolerance.linear -> NO_CURVES
        outside >= -tolerance.linear -> touchingAlong(circle(between * (a.minor / apart)))
        inside >= -tolerance.linear -> touchingAlong(circle(between * ((if (a.minor > b.minor) a.minor else -a.minor) / apart)))
        else -> {
            val along = (apart * apart + a.minor * a.minor - b.minor * b.minor) / (2 * apart)
            val across = sqrt(a.minor * a.minor - along * along)
            val (ahead, aside) = between * (1 / apart) to Vec2(-between.y, between.x) * (1 / apart)
            val crossings = listOf(ahead * along + aside * across, ahead * along - aside * across)
            SurfaceIntersection.Curves(crossings.filter { a.major + it.x > tolerance.linear }.map(circle))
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
