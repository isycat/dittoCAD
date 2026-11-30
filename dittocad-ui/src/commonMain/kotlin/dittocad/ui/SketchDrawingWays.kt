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
import kotlin.math.cos
import kotlin.math.sin

/**
 * The centre of the circle through [a], [b] and [c], or null where they lie all but in one line; through two, [c]
 * null, the middle between them.
 */
fun circleCentre(a: Vec2, b: Vec2, c: Vec2? = null): Vec2? {
    if (c == null) return (a + b) * HALF
    val d = 2 * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y))
    val size = maxOf((b - a).length, (c - a).length, (c - b).length)
    if (size == 0.0 || abs(d) <= NEARLY_IN_LINE * size * size) return null
    val (aa, bb, cc) = Triple(a dot a, b dot b, c dot c)
    return Vec2(
        (aa * (b.y - c.y) + bb * (c.y - a.y) + cc * (a.y - b.y)) / d,
        (aa * (c.x - b.x) + bb * (a.x - c.x) + cc * (b.x - a.x)) / d,
    )
}

/**
 * A circle through [through], two points across it or three on it; each placed on a point of the sketch is held on the
 * circle. Null where three lie in one line.
 */
fun SketchDefinition.withCircleThrough(through: List<Placed>): SketchDefinition? {
    val centre = circleCentre(through[0].at, through[1].at, through.getOrNull(2)?.at) ?: return null
    val (withCentre, middle) = addingPoint(centre.x, centre.y)
    val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, middle, centre.distanceTo(through[0].at)) }
    return withCircle.heldOn(through, circle)
}

/**
 * An arc from [start] to [end] through [via], round whichever way passes [via]; its ends on the points they were placed
 * on, and [via] held on it where it was placed on one. Null where the three lie in one line.
 */
fun SketchDefinition.withArcThrough(start: Placed, end: Placed, via: Placed): SketchDefinition? {
    val centre = circleCentre(start.at, end.at, via.at) ?: return null
    fun angle(p: Vec2) = atan2(p.y - centre.y, p.x - centre.x)
    fun turn(from: Double, to: Double) = (to - from).mod(2 * PI)
    // Counterclockwise from its start: from [start] where that passes [via] first, else from [end].
    val forwards = turn(angle(start.at), angle(via.at)) < turn(angle(start.at), angle(end.at))
    val (first, last) = if (forwards) start to end else end to start
    val (withCentre, middle) = addingPoint(centre.x, centre.y)
    val (withFirst, from) = withCentre.pointAt(first)
    val (withLast, to) = withFirst.pointAt(last)
    val (withArc, arc) = withLast.addingCurve { SketchCurve.Arc(it, middle, from, to, centre.distanceTo(start.at)) }
    return withArc.heldOn(listOf(via), arc)
}

/**
 * A rectangle about [centre] with a corner at [corner], its sides level and upright, and a construction diagonal
 * whose middle is held on the centre, so it stays centred there as it is sized.
 */
fun SketchDefinition.withCentreRectangle(centre: Placed, corner: Placed): SketchDefinition {
    val opposite = centre.at * 2.0 - corner.at
    val before = points.map { it.id }.toSet()
    val drawn = withRectangle(Placed.Free(opposite), corner)
    val added = drawn.points.filter { it.id !in before }
    fun near(at: Vec2) = added.minByOrNull { Vec2(it.x, it.y).distanceTo(at) }?.id
    val from = near(opposite) ?: return drawn
    val to = (corner as? Placed.OnPoint)?.id ?: near(corner.at) ?: return drawn
    val (withDiagonal, diagonal) = drawn.addingCurve { SketchCurve.Line(it, from, to, construction = true) }
    val (withMiddle, middle) = withDiagonal.pointAt(centre)
    return withMiddle.constrained(SketchConstraint.Midpoint(middle, diagonal))
}

/** [this] with each of [placed] that was placed on a point of the sketch held on [curve]. */
private fun SketchDefinition.heldOn(placed: List<Placed>, curve: SketchCurveId): SketchDefinition =
    placed.filterIsInstance<Placed.OnPoint>().fold(this) { sketch, on -> sketch.constrained(SketchConstraint.OnCurve(on.id, curve)) }

private const val HALF = 0.5

// Three points closer to one line than this share of their spread squared have no circle through them worth drawing.
private const val NEARLY_IN_LINE = 1e-9

/**
 * A regular polygon of [sides] about [centre] with a corner at [corner] (report 503): its corners on a construction
 * circle round the centre, its sides held equal, so it stays regular as it is sized, turned or moved. Where [angle] is
 * given, the first corner is held that far round from the sketch's x axis: a construction line from the centre to it at
 * [angle] to a level one from the centre to the circle, a dimension like any other. Without one it turns freely, so a
 * side can be held level or parallel at once. Returns the sketch and the circle, which a radius typed holds; null where
 * the corner is on the centre.
 */
fun SketchDefinition.withPolygon(
    centre: Placed,
    corner: Placed,
    sides: Int,
    angle: String? = null,
): Pair<SketchDefinition, SketchCurveId>? {
    val radius = centre.at.distanceTo(corner.at).takeIf { it > 0.0 } ?: return null
    val start = atan2(corner.at.y - centre.at.y, corner.at.x - centre.at.x)
    val (withCentre, middle) = pointAt(centre)
    val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, middle, radius, construction = true) }
    val (withFirst, first) = withCircle.pointAt(corner)
    val (withCorners, corners) = (1 until sides).fold(withFirst to listOf(first)) { (sketch, made), at ->
        val angle = start + 2 * PI * at / sides
        sketch.addingPoint(centre.at.x + radius * cos(angle), centre.at.y + radius * sin(angle)).let { (next, id) -> next to made + id }
    }
    val (withSides, lines) = corners.indices.fold(withCorners to emptyList<SketchCurveId>()) { (sketch, made), at ->
        sketch.addingCurve { SketchCurve.Line(it, corners[at], corners[(at + 1) % sides]) }.let { (next, id) -> next to made + id }
    }
    val held = corners.map { SketchConstraint.OnCurve(it, circle) } + lines.zipWithNext { a, b -> SketchConstraint.Equal(a, b) }
    val polygon = held.fold(withSides) { sketch, constraint -> sketch.constrained(constraint) }
    return (angle?.let { polygon.turnedHeld(middle, first, circle, centre.at + Vec2(radius, 0.0), it) } ?: polygon) to circle
}

/**
 * [this] with the line from [middle] to [corner] held at [angle] to a level line from [middle] to [circle], drawn to
 * [level], both construction lines.
 */
private fun SketchDefinition.turnedHeld(
    middle: SketchPointId,
    corner: SketchPointId,
    circle: SketchCurveId,
    level: Vec2,
    angle: String,
): SketchDefinition {
    val (withEnd, end) = addingPoint(level.x, level.y)
    val (withAxis, axis) = withEnd.addingCurve { SketchCurve.Line(it, middle, end, construction = true) }
    val (withSpoke, spoke) = withAxis.addingCurve { SketchCurve.Line(it, middle, corner, construction = true) }
    return listOf(
        SketchConstraint.Horizontal(axis),
        SketchConstraint.OnCurve(end, circle),
        SketchConstraint.Angle(axis, spoke, angle),
    ).fold(withSpoke) { sketch, constraint -> sketch.constrained(constraint) }
}

/** The corners of a regular polygon of [sides] about [centre] with one at [corner], as the tool previews it. */
fun polygonCorners(centre: Vec2, corner: Vec2, sides: Int): List<Vec2> {
    val radius = centre.distanceTo(corner)
    val start = atan2(corner.y - centre.y, corner.x - centre.x)
    return (0..sides).map { at -> (start + 2 * PI * at / sides).let { centre + Vec2(cos(it), sin(it)) * radius } }
}

/** The fewest and most sides a polygon is drawn with, and how many it has until another number is typed. */
const val LEAST_SIDES = 3
const val MOST_SIDES = 64
const val FIRST_SIDES = 6
