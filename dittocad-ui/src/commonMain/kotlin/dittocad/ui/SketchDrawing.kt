package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * The point a tool was placed at: the sketch's own where it was placed on one, else a new point there, held on the
 * curve it was placed on or halfway along the line it was placed in the middle of.
 */
fun SketchDefinition.pointAt(placed: Placed): Pair<SketchDefinition, SketchPointId> = when (placed) {
    is Placed.OnPoint -> this to placed.id
    is Placed.OnCurve -> addingPoint(placed.at.x, placed.at.y).let { (next, id) ->
        next.constrained(SketchConstraint.OnCurve(id, placed.curve)) to id
    }
    is Placed.OnMiddle -> addingPoint(placed.at.x, placed.at.y).let { (next, id) ->
        next.constrained(SketchConstraint.Midpoint(id, placed.line)) to id
    }
    is Placed.Free -> addingPoint(placed.at.x, placed.at.y)
}

/** A line from [from] to [to]; one drawn within a few degrees of level or upright is held so. Returns the sketch and its end. */
fun SketchDefinition.withLine(from: Placed, to: Placed): Pair<SketchDefinition, SketchPointId> {
    val (withStart, start) = pointAt(from)
    val (withEnd, end) = withStart.pointAt(to)
    val (withLine, line) = withEnd.addingCurve { SketchCurve.Line(it, start, end) }
    val along = to.at - from.at
    val angle = abs(atan2(along.y, along.x)) * DEGREES
    val held = when {
        angle < SNAP_DEGREES || angle > HALF_TURN - SNAP_DEGREES -> SketchConstraint.Horizontal(line)
        abs(angle - QUARTER_TURN) < SNAP_DEGREES -> SketchConstraint.Vertical(line)
        else -> null
    }
    return (held?.let(withLine::constrained) ?: withLine) to end
}

/**
 * A rectangle with opposite corners at [first] and [second], and its other two at [across] and [up], each on a point of
 * the sketch where one is there; its sides held level and upright. A side the sketch already has, between the same two
 * points, is not drawn again.
 */
fun SketchDefinition.withRectangle(
    first: Placed,
    second: Placed,
    across: Placed = Placed.Free(Vec2(second.at.x, first.at.y)),
    up: Placed = Placed.Free(Vec2(first.at.x, second.at.y)),
): SketchDefinition {
    val (withA, a) = pointAt(first)
    val (withB, b) = withA.pointAt(across)
    val (withC, c) = withB.pointAt(second)
    val (withD, d) = withC.pointAt(up)
    val corners = listOf(a, b, c, d)
    return (0 until RECTANGLE_SIDES).fold(withD) { sketch, side ->
        val (from, to) = corners[side] to corners[(side + 1) % RECTANGLE_SIDES]
        val there = sketch.curves.filterIsInstance<SketchCurve.Line>().any { setOf(it.start, it.end) == setOf(from, to) }
        if (there) {
            sketch
        } else {
            sketch.addingCurve { SketchCurve.Line(it, from, to) }.let { (next, line) ->
                next.constrained(if (side % 2 == 0) SketchConstraint.Horizontal(line) else SketchConstraint.Vertical(line))
            }
        }
    }
}

/** A circle around [centre] through [rim]. */
fun SketchDefinition.withCircle(centre: Placed, rim: Vec2): SketchDefinition {
    val (withCentre, middle) = centreAt(centre)
    return withCentre.addingCurve {
        SketchCurve.Circle(it, middle, centre.at.distanceTo(rim))
    }.let { (next, id) -> next.heldAt(centre, id) }
}

/**
 * The point a circle's or an arc's centre was placed at: a new point of its own, even on a point of the sketch, so
 * what holds it there is a constraint to see and take away ([heldAt]), never a point shared for good.
 */
private fun SketchDefinition.centreAt(placed: Placed): Pair<SketchDefinition, SketchPointId> =
    if (placed is Placed.OnPoint) addingPoint(placed.at.x, placed.at.y) else pointAt(placed)

/** Round [round], its centre placed [at] a point of the sketch: concentric with the round centred there, else on the point. */
private fun SketchDefinition.heldAt(at: Placed, round: SketchCurveId): SketchDefinition {
    if (at !is Placed.OnPoint) return this
    val centre = curves.first { it.id == round }.centre ?: return this
    val around = curves.firstOrNull { it.id != round && it.centre == at.id }
    return constrained(around?.let { SketchConstraint.Concentric(round, it.id) } ?: SketchConstraint.Coincident(centre, at.id))
}

/** An arc around [centre], counterclockwise from [start] to where [end] points, at the radius [start] gives it. */
fun SketchDefinition.withArc(centre: Placed, start: Placed, end: Placed): SketchDefinition {
    val radius = centre.at.distanceTo(start.at)
    val towards = end.at - centre.at
    val onCircle = if (end is Placed.OnPoint) end else Placed.Free(centre.at + towards * (radius / towards.length))
    val (withCentre, middle) = centreAt(centre)
    val (withStart, first) = withCentre.pointAt(start)
    val (withEnd, last) = withStart.pointAt(onCircle)
    return withEnd.addingCurve { SketchCurve.Arc(it, middle, first, last, radius) }.let { (next, id) -> next.heldAt(centre, id) }
}

// How near level or upright a line is held so, and a rectangle's sides.
private const val SNAP_DEGREES = 2.0
private const val DEGREES = 180.0 / PI
private const val QUARTER_TURN = 90.0
private const val HALF_TURN = 180.0
private const val RECTANGLE_SIDES = 4
