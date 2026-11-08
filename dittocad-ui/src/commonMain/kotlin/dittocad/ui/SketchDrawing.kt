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

/** The point a tool was placed at: the sketch's own where it was placed on one, else a new point there. */
fun SketchDefinition.pointAt(placed: Placed): Pair<SketchDefinition, SketchPointId> = when (placed) {
    is Placed.OnPoint -> this to placed.id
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

/** A rectangle with opposite corners at [first] and [second], its sides held level and upright. */
fun SketchDefinition.withRectangle(first: Placed, second: Placed): SketchDefinition {
    val (withA, a) = pointAt(first)
    val (withB, b) = withA.addingPoint(second.at.x, first.at.y)
    val (withC, c) = withB.pointAt(second)
    val (withD, d) = withC.addingPoint(first.at.x, second.at.y)
    val corners = listOf(a, b, c, d)
    val (drawn, sides) = (0 until RECTANGLE_SIDES).fold(withD to emptyList<SketchCurveId>()) { (sketch, lines), side ->
        sketch.addingCurve { SketchCurve.Line(it, corners[side], corners[(side + 1) % RECTANGLE_SIDES]) }.let { (next, line) ->
            next to
                lines + line
        }
    }
    val (bottom, right, top, left) = sides
    return listOf(
        SketchConstraint.Horizontal(bottom),
        SketchConstraint.Vertical(right),
        SketchConstraint.Horizontal(top),
        SketchConstraint.Vertical(left),
    ).fold(drawn, SketchDefinition::constrained)
}

/** A circle around [centre] through [rim]. */
fun SketchDefinition.withCircle(centre: Placed, rim: Vec2): SketchDefinition {
    val (withCentre, middle) = pointAt(centre)
    return withCentre.addingCurve { SketchCurve.Circle(it, middle, centre.at.distanceTo(rim)) }.first
}

/** An arc around [centre], counterclockwise from [start] to where [end] points, at the radius [start] gives it. */
fun SketchDefinition.withArc(centre: Placed, start: Placed, end: Placed): SketchDefinition {
    val radius = centre.at.distanceTo(start.at)
    val towards = end.at - centre.at
    val onCircle = if (end is Placed.OnPoint) end else Placed.Free(centre.at + towards * (radius / towards.length))
    val (withCentre, middle) = pointAt(centre)
    val (withStart, first) = withCentre.pointAt(start)
    val (withEnd, last) = withStart.pointAt(onCircle)
    return withEnd.addingCurve { SketchCurve.Arc(it, middle, first, last, radius) }.first
}

// How near level or upright a line is held so, and a rectangle's sides.
private const val SNAP_DEGREES = 2.0
private const val DEGREES = 180.0 / PI
private const val QUARTER_TURN = 90.0
private const val HALF_TURN = 180.0
private const val RECTANGLE_SIDES = 4
