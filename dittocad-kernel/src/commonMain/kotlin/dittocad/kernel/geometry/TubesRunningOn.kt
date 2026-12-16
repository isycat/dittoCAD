package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Where two tubes of one radius r meet whose spines lie in one plane and touch there, as a straight fillet's cylinder
 * and the torus of the corner round it runs on into, or the tori of two corner rounds in turn: in closed form, with no
 * cell searched. A point h above the plane lies on a tube where its foot in the plane lies √(r² − h²) from the spine, so
 * the curve is the plane's points as far from both spines, lifted. Where the spines touch at P, the points along their
 * shared normal there are one such set, lifted to the circle of radius r about P square to the spines: the tubes touch
 * all along it. The other is the conic through P where each spine moved out towards the other's side meets the other's
 * moved alike, a parabola for a line and a circle, an ellipse or a hyperbola for two circles. Lifted, it is one loop
 * through P ± r up the plane's normal, where it crosses the circle, to where the moved spines meet at the full radius
 * in the plane; each quarter of it is a [TubeSeam], whose parameter stays regular where the spines touch.
 *
 * Null for any other pair: tubes of different radii, spines out of one plane or not touching.
 */
internal fun tubesRunningOn(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection.Curves? = when {
    a is Sphere && b is Torus -> ballInTube(a, b, tolerance)
    a is Torus && b is Sphere -> ballInTube(b, a, tolerance)
    else -> runningOn(a, b, tolerance)?.let(::loopAndCircle)
}

/** Two tubes' spines, [first] and [second], of one radius, in [plane], touching at [touch]. */
private class RunningOn(val first: Spined, val second: Spined, val plane: Frame, val touch: Vec3)

private fun runningOn(a: Surface, b: Surface, tolerance: Tolerance): RunningOn? {
    val first = Spined.of(a) ?: return null
    val second = Spined.of(b) ?: return null
    val plane = (first.plane ?: second.plane)?.takeIf {
        abs(first.radius - second.radius) <= tolerance.linear && first.liesIn(it, tolerance) && second.liesIn(it, tolerance)
    }
    return plane?.let { held -> touchOf(first.spine, second.spine, held, tolerance)?.let { RunningOn(first, second, held, it) } }
}

/**
 * The circle the tubes touch along and the loop's four quarters, or null where a quarter cannot be followed from where
 * the spines touch to the plane: the region is then searched.
 */
private fun loopAndCircle(on: RunningOn): SurfaceIntersection.Curves? {
    val radius = on.first.radius
    val up = on.plane.z
    val tangent = tangentAt(on.first.spine, on.touch)
    val across = up cross tangent
    val ends = listOf(1.0, -1.0).flatMap { toward ->
        val one = movedSpine(on.first.spine, across * toward, on.touch, radius)
        val other = movedSpine(on.second.spine, across * -toward, on.touch, radius)
        movedMeeting(one, other, on.plane).map { it to toward }
    }
    val seams = ends.flatMap { (end, toward) ->
        listOf(1.0, -1.0).map { lift ->
            val frame = if (lift > 0.0) on.plane else Frame(on.touch, on.plane.y, on.plane.x)
            TubeSeam(
                on.first.spine,
                on.second.spine,
                frame,
                radius,
                sideOf(on.first.spine, frame.z, on.touch, across * toward),
                sideOf(on.second.spine, frame.z, on.touch, across * -toward),
                on.touch + up * (lift * radius),
                end,
            )
        }
    }
    if (seams.any { outcomeOf { it.point(1.0) } is Outcome.Failed }) return null
    val circle = Circle(Frame.fromZ(on.touch, tangent), radius)
    val crossings = listOf(on.touch + up * radius, on.touch - up * radius) + ends.map { it.first }
    return SurfaceIntersection.Curves(seams + circle, crossings, listOf(circle))
}

/**
 * A ball of the tube's own radius about a point of its spine, as a corner's ball the round it ends runs on into: it lies
 * inside the tube and touches it all round the tube's circle about its centre, and they share nothing else. Null where
 * the ball is not so.
 */
private fun ballInTube(ball: Sphere, tube: Torus, tolerance: Tolerance): SurfaceIntersection.Curves? {
    val spine = Circle(tube.frame, tube.major)
    val centre = ball.frame.origin
    val on = spine.point(spine.parameter(centre))
    if (abs(ball.radius - tube.minor) > tolerance.linear || on.distanceTo(centre) > tolerance.linear) return null
    val circle = Circle(Frame.fromZ(on, tangentAt(spine, on)), tube.minor)
    return SurfaceIntersection.Curves(listOf(circle), touching = listOf(circle))
}

/** A tube's spine, a line or a circle, its [radius], and the plane a circle's spine holds, which a line's does not fix. */
private class Spined(val spine: Curve, val radius: Double, val plane: Frame?) {
    fun liesIn(frame: Frame, tolerance: Tolerance): Boolean = when (spine) {
        is Line -> abs(spine.direction dot frame.z) <= tolerance.angular &&
            abs((spine.origin - frame.origin) dot frame.z) <= tolerance.linear
        is Circle -> (spine.frame.z cross frame.z).length <= tolerance.angular &&
            abs((spine.frame.origin - frame.origin) dot frame.z) <= tolerance.linear
        else -> false
    }

    companion object {
        /** A cylinder's axis, or a torus's circle of centres, with its plane; null for any other surface. */
        fun of(surface: Surface): Spined? = when (surface) {
            is Cylinder -> Spined(Line(surface.frame.origin, surface.frame.z), surface.radius, null)
            is Torus -> Spined(Circle(surface.frame, surface.major), surface.minor, surface.frame)
            else -> null
        }
    }
}

/** The point where two spines in [plane] touch, a line and a circle or two circles; null where they do not. */
private fun touchOf(first: Curve, second: Curve, plane: Frame, tolerance: Tolerance): Vec3? = when {
    first is Line && second is Circle -> lineTouch(first, second, tolerance)
    first is Circle && second is Line -> lineTouch(second, first, tolerance)
    first is Circle && second is Circle -> circlesTouch(first, second, tolerance)
    else -> null
}?.let { it - plane.z * ((it - plane.origin) dot plane.z) }

private fun lineTouch(line: Line, circle: Circle, tolerance: Tolerance): Vec3? {
    val centre = circle.frame.origin
    val foot = line.point(line.parameter(centre))
    val apart = centre - foot
    val distance = apart.length
    return (centre - apart * (circle.radius / distance)).takeIf { abs(distance - circle.radius) <= tolerance.linear }
}

private fun circlesTouch(first: Circle, second: Circle, tolerance: Tolerance): Vec3? {
    val between = second.frame.origin - first.frame.origin
    val distance = between.length
    if (distance <= tolerance.linear) return null
    val way = between / distance
    val (r1, r2) = first.radius to second.radius
    return when {
        abs(distance - (r1 + r2)) <= tolerance.linear -> first.frame.origin + way * r1
        abs(distance - abs(r1 - r2)) > tolerance.linear -> null
        r1 >= r2 -> first.frame.origin + way * r1
        else -> second.frame.origin - way * r2
    }
}

/** The unit tangent of a spine at its point [at]. */
private fun tangentAt(spine: Curve, at: Vec3): Vec3 = spine.derivative(spine.parameter(at)).normalized()

/**
 * The side a [TubeSeam] in a frame of z [up] takes for [spine], for its surface to lie towards [toward] from the spine at
 * [touch]: +1 where that is z × the spine's tangent.
 */
private fun sideOf(spine: Curve, up: Vec3, touch: Vec3, toward: Vec3): Double =
    if (((up cross spine.derivative(spine.parameter(touch))) dot toward) >= 0.0) 1.0 else -1.0

/** A spine moved out in its plane by a distance towards one side, as a line `n·p = d` or a circle about a centre. */
private sealed interface MovedSpine {
    data class Straight(val normal: Vec3, val offset: Double) : MovedSpine

    data class Ring(val centre: Vec3, val radius: Double) : MovedSpine
}

private fun movedSpine(spine: Curve, toward: Vec3, touch: Vec3, by: Double): MovedSpine = when (spine) {
    is Line -> {
        val normal = toward - spine.direction * (toward dot spine.direction)
        val unit = normal.normalized()
        MovedSpine.Straight(unit, (touch dot unit) + by)
    }
    is Circle -> {
        val outward = if (((touch - spine.frame.origin) dot toward) >= 0.0) 1.0 else -1.0
        MovedSpine.Ring(spine.frame.origin, spine.radius + by * outward)
    }
    else -> error("only a line or a circle is a spine here")
}

/**
 * Where two spines moved out, [one] and [other], meet in [plane]: none, where they part, or two points either side of
 * where the spines touch. Moved towards each other's sides they cross; moved away they part, or meet only where the
 * spines touch again, where the conic is the spines' shared normal.
 */
private fun movedMeeting(one: MovedSpine, other: MovedSpine, plane: Frame): List<Vec3> = when {
    one is MovedSpine.Straight && other is MovedSpine.Ring -> lineRing(one, other, plane)
    one is MovedSpine.Ring && other is MovedSpine.Straight -> lineRing(other, one, plane)
    one is MovedSpine.Ring && other is MovedSpine.Ring -> ringRing(one, other, plane)
    else -> emptyList()
}

private fun lineRing(line: MovedSpine.Straight, ring: MovedSpine.Ring, plane: Frame): List<Vec3> {
    if (ring.radius <= 0.0) return emptyList()
    val along = plane.z cross line.normal
    val foot = ring.centre + line.normal * (line.offset - (line.normal dot ring.centre))
    val square = ring.radius * ring.radius - (foot - ring.centre).let { it dot it }
    if (square <= 0.0) return emptyList()
    val reach = sqrt(square)
    return listOf(foot + along * reach, foot - along * reach)
}

private fun ringRing(one: MovedSpine.Ring, other: MovedSpine.Ring, plane: Frame): List<Vec3> {
    if (one.radius <= 0.0 || other.radius <= 0.0) return emptyList()
    val between = other.centre - one.centre
    val distance = between.length
    val way = between / distance
    val along = (one.radius * one.radius - other.radius * other.radius + distance * distance) / (2 * distance)
    val square = one.radius * one.radius - along * along
    if (square <= 0.0) return emptyList()
    val reach = sqrt(square)
    val foot = one.centre + way * along
    val across = plane.z cross way
    return listOf(foot + across * reach, foot - across * reach)
}
