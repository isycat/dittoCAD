package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

// A size is seen only where what it measures is drawn (report 319): on a closed sketch nothing of the sketch is drawn
// but the outlines of the regions a feature made a volume of, as that volume's edges.

/** Points on what [constraint] sizes: the points it spaces, and points along each curve it sizes; none for any other. */
internal fun measuredOn(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch): List<Vec2> {
    val points = solved.geometry.points
    fun along(id: SketchCurveId) = sketch.curves.firstOrNull { it.id == id }?.let { pointsOn(it, solved) }.orEmpty()
    return when (constraint) {
        is SketchConstraint.Distance -> listOfNotNull(points[constraint.a], points[constraint.b])
        is SketchConstraint.HorizontalDistance -> listOfNotNull(points[constraint.a], points[constraint.b])
        is SketchConstraint.VerticalDistance -> listOfNotNull(points[constraint.a], points[constraint.b])
        is SketchConstraint.Radius -> along(constraint.curve)
        is SketchConstraint.Angle -> along(constraint.a) + along(constraint.b)
        is SketchConstraint.Offset -> along(constraint.curve) + along(constraint.from)
        is SketchConstraint.PointGap -> listOfNotNull(points[constraint.point]) + along(constraint.curve)
        is SketchConstraint.CurveGap -> along(constraint.a) + along(constraint.b)
        else -> emptyList()
    }
}

/**
 * Points along [curve] as solved: a line's ends and middle; a circle's four points level and upright of its centre; an
 * arc's ends and middle.
 */
internal fun pointsOn(curve: SketchCurve, solved: SolvedSketch): List<Vec2> {
    val points = solved.geometry.points
    val (from, to, centre) = when (curve) {
        is EquationCurve, is SketchCurve.Spline -> return solved.geometry.traces[curve.id]?.let {
            listOf(it.first(), it[it.size / 2], it.last())
        }.orEmpty()
        is SketchCurve.Line -> Triple(points[curve.start], points[curve.end], null)
        is SketchCurve.Circle -> Triple(null, null, points[curve.centre])
        is SketchCurve.Arc -> Triple(points[curve.start], points[curve.end], points[curve.centre])
    }
    val radius = solved.geometry.radii[curve.id]
    return when {
        curve is SketchCurve.Line && from != null && to != null -> listOf(from, (from + to) * HALF, to)
        curve is SketchCurve.Circle && centre != null && radius != null -> circlePoints(centre, radius)
        curve is SketchCurve.Arc && centre != null && from != null && to != null -> arcPoints(centre, from, to)
        else -> emptyList()
    }
}

/** A circle's four points level and upright of its [centre]. */
private fun circlePoints(centre: Vec2, radius: Double): List<Vec2> =
    listOf(Vec2(radius, 0.0), Vec2(0.0, radius), Vec2(-radius, 0.0), Vec2(0.0, -radius)).map { centre + it }

/** An arc's [start], its middle and its [end], counterclockwise about [centre]. */
private fun arcPoints(centre: Vec2, start: Vec2, end: Vec2): List<Vec2> {
    val from = atan2(start.y - centre.y, start.x - centre.x)
    val sweep = (atan2(end.y - centre.y, end.x - centre.x) - from).let { if (it <= 0.0) it + 2 * PI else it }
    val middle = from + sweep * HALF
    return listOf(start, centre + Vec2(cos(middle), sin(middle)) * start.distanceTo(centre), end)
}

/** [sizes] of a closed sketch that measure only what [loops], the outlines a feature swept, draw as its volume's edges. */
internal fun drawnOn(sizes: List<SketchSize>, loops: List<ProfileLoop>): List<SketchSize> = sizes.filter { size ->
    size.on.isNotEmpty() && size.on.all { point -> loops.any { it.passesThrough(point) } }
}

/** Whether [point] is on this loop, within a hair of it. */
private fun ProfileLoop.passesThrough(point: Vec2): Boolean = when (this) {
    is ProfileLoop.Round -> abs(point.distanceTo(centre) - radius) <= HAIR * maxOf(1.0, radius)
    is ProfileLoop.Path -> (
        listOf(start) + segments.map {
            it.end
        }
        ).zip(segments).any { (from, segment) -> segment.passesThrough(from, point) }
}

/** Whether [point] is on this piece of a loop, from [from]: on a line between its ends, on an arc's circle within its turn. */
private fun Segment.passesThrough(from: Vec2, point: Vec2): Boolean = when (this) {
    is Segment.LineTo -> {
        val along = end - from
        val squared = along dot along
        val t = if (squared == 0.0) 0.0 else (((point - from) dot along) / squared).coerceIn(0.0, 1.0)
        point.distanceTo(from + along * t) <= HAIR * maxOf(1.0, kotlin.math.sqrt(squared))
    }
    is Segment.ArcTo -> {
        val radius = from.distanceTo(centre)
        val onCircle = abs(point.distanceTo(centre) - radius) <= HAIR * maxOf(1.0, radius)
        onCircle && turnOf(from, point) <= turnOf(from, end) + HAIR
    }
    is Segment.CurveTo -> {
        val nearest = curve.point(curve.parameter(Vec3(point.x, point.y, 0.0)))
        Vec2(nearest.x, nearest.y).distanceTo(point) <= HAIR * maxOf(1.0, from.distanceTo(end))
    }
}

/** How far round this arc's way, from 0 to a whole turn, [to] is from [from] about its centre. */
private fun Segment.ArcTo.turnOf(from: Vec2, to: Vec2): Double {
    val turn = atan2(to.y - centre.y, to.x - centre.x) - atan2(from.y - centre.y, from.x - centre.x)
    val signed = if (counterclockwise) turn else -turn
    return ((signed % (2 * PI)) + 2 * PI) % (2 * PI)
}

private const val HALF = 0.5

// How near a point must be to an outline, as a share of the outline's size, to be on it: the solver's own rounding.
private const val HAIR = 1e-9
