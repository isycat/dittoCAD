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
fun SketchDefinition.withLine(from: Placed, to: Placed, angle: String? = null): Pair<SketchDefinition, SketchPointId> {
    val (withStart, start) = pointAt(from)
    val (withEnd, end) = withStart.pointAt(to)
    val (withLine, line) = withEnd.addingCurve { SketchCurve.Line(it, start, end) }
    if (angle != null) {
        val (withLevel, level) = withLine.addingPoint(from.at.x + from.at.distanceTo(to.at), from.at.y)
        val (drawn, axis) = withLevel.addingCurve { SketchCurve.Line(it, start, level, construction = true) }
        return drawn.constrained(SketchConstraint.Horizontal(axis)).constrained(SketchConstraint.Angle(axis, line, angle)) to end
    }
    return (levelOrUpright(line, to.at - from.at)?.let(withLine::constrained) ?: withLine) to end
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
    val (drawn, sides) = corners.indices.fold(withD to emptyList<SketchCurveId>()) { (sketch, ids), side ->
        val (from, to) = corners[side] to corners[(side + 1) % RECTANGLE_SIDES]
        val there = linesBetween[setOf(from, to)]
        val (next, line) = there?.let { sketch to it } ?: sketch.addingCurve { SketchCurve.Line(it, from, to) }
        next to ids + line
    }
    val level = SketchConstraint.Horizontal(sides.first())
    val rectangle = if (level in constraints) drawn else drawn.constrained(level)
    return sides.indices.fold(rectangle) { sketch, side ->
        val a = sides[side]
        val b = sides[(side + 1) % RECTANGLE_SIDES]
        if (b in rightAngles[a].orEmpty()) sketch else sketch.constrained(SketchConstraint.Perpendicular(a, b))
    }
}

internal fun SketchDefinition.rectangleCorner(index: Int): Boolean {
    val angle = constraints.getOrNull(index) as? SketchConstraint.Perpendicular ?: return false
    val a = curvesById[angle.a] as? SketchCurve.Line ?: return false
    val b = curvesById[angle.b] as? SketchCurve.Line ?: return false
    val vertex = a.ends.intersect(b.ends.toSet()).singleOrNull() ?: return false
    fun opposite(line: SketchCurve.Line): Set<SketchPointId> {
        val end = line.ends.single { it != vertex }
        return rightAngles[line.id].orEmpty().mapNotNullTo(mutableSetOf()) { id ->
            curvesById[id]?.ends?.takeIf { end in it }?.singleOrNull { it != end && it != vertex }
        }
    }
    return opposite(a).intersect(opposite(b)).any { corner ->
        val c = linesBetween[(a.ends - vertex + corner).toSet()]
        val d = linesBetween[(b.ends - vertex + corner).toSet()]
        c != null && d != null && d in rightAngles[c].orEmpty()
    }
}

internal fun SketchDefinition.heldOn(placed: Placed, curve: SketchCurveId): SketchDefinition {
    if (placed is Placed.Free) return this
    val (withPoint, point) = pointAt(placed)
    return withPoint.constrained(SketchConstraint.OnCurve(point, curve))
}

fun SketchDefinition.withCircle(centre: Placed, rim: Vec2): SketchDefinition = withCircle(centre, Placed.Free(rim))

/** A circle around [centre] through [rim]. */
fun SketchDefinition.withCircle(centre: Placed, rim: Placed): SketchDefinition {
    val radius = centre.at.distanceTo(rim.at).takeIf { it > 0.0 } ?: return this
    val (withCentre, middle) = centreAt(centre)
    val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, middle, radius) }
    return withCircle.heldAt(centre, circle).heldOn(rim, circle)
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
    val centre = curvesById.getValue(round).centre ?: return this
    val around = curves.firstOrNull { it.id != round && it.centre == at.id }
    return constrained(around?.let { SketchConstraint.Concentric(round, it.id) } ?: SketchConstraint.Coincident(centre, at.id))
}

/** An arc around [centre], counterclockwise from [start] to where [end] points, at the radius [start] gives it. */
fun SketchDefinition.withArc(centre: Placed, start: Placed, end: Placed): SketchDefinition {
    val radius = centre.at.distanceTo(start.at)
    val towards = end.at - centre.at
    val onCircle = if (end is Placed.Free) Placed.Free(centre.at + towards * (radius / towards.length)) else end
    val (withCentre, middle) = centreAt(centre)
    val (withStart, first) = withCentre.pointAt(start)
    val (withEnd, last) = withStart.pointAt(onCircle)
    return withEnd.addingCurve { SketchCurve.Arc(it, middle, first, last, radius) }.let { (next, id) -> next.heldAt(centre, id) }
}

/**
 * A slot, its round ends around [first] and [second] and as wide as [side] lies off the line between them: a line along
 * each side, touching both ends, the ends as round as each other, and a construction line from centre to centre, held
 * level or upright where drawn within a few degrees of it. Nothing where the centres or the width come to nothing.
 */
fun SketchDefinition.withSlot(
    first: Placed,
    second: Placed,
    side: Placed,
    length: String? = null,
    width: String? = null,
): SketchDefinition {
    val along = (second.at - first.at).takeIf { it.length > 0.0 }?.let { it * (1 / it.length) } ?: return this
    val across = Vec2(-along.y, along.x)
    val offset = (side.at - first.at) dot across
    val half = abs(offset).takeIf { it > 0.0 } ?: return this
    val (withNear, near) = centreAt(first)
    val (withFar, far) = withNear.centreAt(second)
    val (withCentres, centres) = withFar.addingCurve { SketchCurve.Line(it, near, far, construction = true) }
    // The corners, round from the near end's left: along the left side, round the far end, back along the right.
    val (withCorners, corners) = listOf(
        first.at + across * half,
        second.at + across * half,
        second.at - across * half,
        first.at - across * half,
    )
        .fold(withCentres to emptyList<SketchPointId>()) { (sketch, made), at ->
            sketch.addingPoint(at.x, at.y).let { (next, id) ->
                next to
                    made + id
            }
        }
    val (nearLeft, farLeft, farRight, nearRight) = corners
    val (withLeft, left) = withCorners.addingCurve { SketchCurve.Line(it, nearLeft, farLeft) }
    val (withRight, right) = withLeft.addingCurve { SketchCurve.Line(it, farRight, nearRight) }
    val (withFarEnd, farEnd) = withRight.addingCurve { SketchCurve.Arc(it, far, farRight, farLeft, half) }
    val (withNearEnd, nearEnd) = withFarEnd.addingCurve { SketchCurve.Arc(it, near, nearLeft, nearRight, half) }
    val level = levelOrUpright(centres, second.at - first.at)
    return (
        listOf(
            SketchConstraint.Tangent(left, farEnd, farLeft),
            SketchConstraint.Tangent(left, nearEnd, nearLeft),
            SketchConstraint.Tangent(right, farEnd, farRight),
            SketchConstraint.Tangent(right, nearEnd, nearRight),
            SketchConstraint.Equal(nearEnd, farEnd),
        ) + listOfNotNull(
            level,
            length?.let { SketchConstraint.Distance(near, far, it) },
            width?.let { SketchConstraint.Distance(nearLeft, nearRight, it) },
        )
        ).fold(withNearEnd) { sketch, constraint -> sketch.constrained(constraint) }
        .heldAt(first, nearEnd).heldAt(second, farEnd)
        .heldOn(side, if (offset > 0.0) left else right)
}

/**
 * A slot's width square across it at [side], from centres [first] to [second]: from the far side, as far off the line
 * between the centres, to [side]. Null where the centres are one.
 */
fun slotAcross(first: Vec2, second: Vec2, side: Vec2): Pair<Vec2, Vec2>? {
    val along = (second - first).takeIf { it.length > 0.0 }?.let { it * (1 / it.length) } ?: return null
    val foot = first + along * ((side - first) dot along)
    return foot * 2.0 - side to side
}

/** The outline of the slot [withSlot] would draw, round from the near end's left, closed, in short steps round its ends. */
fun slotOutline(first: Vec2, second: Vec2, side: Vec2): List<Vec2> {
    val along = (second - first).takeIf { it.length > 0.0 }?.let { it * (1 / it.length) } ?: return emptyList()
    val across = Vec2(-along.y, along.x)
    val half = abs((side - first) dot across)
    val start = atan2(across.y, across.x)
    fun end(centre: Vec2, from: Double) = (0..SLOT_STEPS).map { step ->
        (from + PI * step / SLOT_STEPS).let { centre + Vec2(kotlin.math.cos(it), kotlin.math.sin(it)) * half }
    }
    return end(first, start) + end(second, start + PI) + (first + across * half)
}

/** [line], drawn [along], held level or upright where it lies within a few degrees of either; else nothing. */
private fun levelOrUpright(line: SketchCurveId, along: Vec2): SketchConstraint? {
    val angle = abs(atan2(along.y, along.x)) * DEGREES
    return when {
        angle < SNAP_DEGREES || angle > HALF_TURN - SNAP_DEGREES -> SketchConstraint.Horizontal(line)
        abs(angle - QUARTER_TURN) < SNAP_DEGREES -> SketchConstraint.Vertical(line)
        else -> null
    }
}

// How near level or upright a line is held so, and a rectangle's sides.
private const val SNAP_DEGREES = 2.0
private const val DEGREES = 180.0 / PI
private const val QUARTER_TURN = 90.0
private const val HALF_TURN = 180.0
private const val RECTANGLE_SIDES = 4

// How finely a slot's ends are drawn while it is placed.
private const val SLOT_STEPS = 24
