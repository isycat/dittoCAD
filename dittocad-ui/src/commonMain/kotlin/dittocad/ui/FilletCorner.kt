package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A corner of a sketch that can be rounded: the point [corner] where two lines meet and only they, [first] and
 * [second], with the far end of each, as [solved] has them; null where [corner] is no such point, or its lines lie
 * in one line.
 */
class FilletCorner(val corner: SketchPointId, val first: SketchCurve.Line, val second: SketchCurve.Line) {
    companion object {
        fun at(sketch: SketchDefinition, solved: SolvedSketch, corner: SketchPointId): FilletCorner? {
            val meeting = sketch.curves.filter { corner in it.points }
            val lines = meeting.filterIsInstance<SketchCurve.Line>().takeIf { it.size == 2 && meeting.size == 2 } ?: return null
            val (first, second) = lines
            val places = listOf(corner, first.far(corner), second.far(corner)).mapNotNull(solved.geometry.points::get)
            val turns = places.size == CORNER_AND_ENDS &&
                angleBetween(places[1] - places[0], places[2] - places[0]).let { it > STRAIGHT_ENOUGH && it < PI_LESS }
            return FilletCorner(corner, first, second).takeIf { turns }
        }
    }
}

/** The end of [this] line that is not [corner]. */
fun SketchCurve.Line.far(corner: SketchPointId): SketchPointId = if (start == corner) end else start

/**
 * [this] sketch with [fillet]'s corner rounded to [radius], written as [written]: each line ends where an arc of that
 * radius touches it, the arc between them held touching both, and its radius a dimension. The corner's point goes,
 * and with it what held it, unless something else of the sketch still uses it. Null where the radius does not fit:
 * the arc would touch a line beyond its far end.
 */
fun SketchDefinition.filleted(solved: SolvedSketch, fillet: FilletCorner, radius: Double, written: String): SketchDefinition? {
    val points = solved.geometry.points
    val at = points.getValue(fillet.corner)
    val towardsFirst = points.getValue(fillet.first.far(fillet.corner)) - at
    val towardsSecond = points.getValue(fillet.second.far(fillet.corner)) - at
    val half = angleBetween(towardsFirst, towardsSecond) / 2
    // The arc touches each line this far from the corner, and its centre lies on the bisector at the radius's reach.
    val along = radius / tan(half)
    if (along >= length(towardsFirst) || along >= length(towardsSecond)) return null
    val (u, v) = unit(towardsFirst) to unit(towardsSecond)
    val centre = at + unit(u + v) * (radius / sin(half))
    val (touchFirst, touchSecond) = (at + u * along) to (at + v * along)
    val (withFirst, onFirst) = addingPoint(touchFirst.x, touchFirst.y)
    val (withSecond, onSecond) = withFirst.addingPoint(touchSecond.x, touchSecond.y)
    val (withCentre, middle) = withSecond.addingPoint(centre.x, centre.y)
    // Counterclockwise from one touch to the other, the short way round the corner.
    val (start, end) = if (cross(touchFirst - centre, touchSecond - centre) > 0) onFirst to onSecond else onSecond to onFirst
    val (withArc, arc) = withCentre.addingCurve { SketchCurve.Arc(it, middle, start, end, radius) }
    val moved = withArc.copy(
        curves = withArc.curves.map { curve ->
            when (curve.id) {
                fillet.first.id -> fillet.first.ending(fillet.corner, onFirst)
                fillet.second.id -> fillet.second.ending(fillet.corner, onSecond)
                else -> curve
            }
        },
    )
    val rounded = moved
        .constrained(SketchConstraint.Tangent(fillet.first.id, arc, at = onFirst))
        .constrained(SketchConstraint.Tangent(fillet.second.id, arc, at = onSecond))
        .constrained(SketchConstraint.Radius(arc, written))
    val used = rounded.curves.flatMap(SketchCurve::points).toSet()
    return if (fillet.corner in used) rounded else rounded.without(listOf(SketchItem.Point(fillet.corner)))
}

/** [this] line with its end at [corner] moved to [point]. */
private fun SketchCurve.Line.ending(corner: SketchPointId, point: SketchPointId): SketchCurve.Line =
    if (start == corner) copy(start = point) else copy(end = point)

/** The radius a fillet starts at, at [fillet]'s corner: a quarter of the shorter line, so it always fits. */
fun startingRadius(solved: SolvedSketch, fillet: FilletCorner): Double {
    val at = solved.geometry.points.getValue(fillet.corner)
    val lengths = listOf(fillet.first, fillet.second).map { length(solved.geometry.points.getValue(it.far(fillet.corner)) - at) }
    val half = angleBetween(
        solved.geometry.points.getValue(fillet.first.far(fillet.corner)) - at,
        solved.geometry.points.getValue(fillet.second.far(fillet.corner)) - at,
    ) / 2
    // Where the arc touches is radius / tan(half) from the corner: a quarter of the shorter line there.
    return lengths.min() / QUARTER * tan(half)
}

private fun length(v: Vec2): Double = sqrt(v dot v)

private fun unit(v: Vec2): Vec2 = v * (1 / length(v))

private fun cross(a: Vec2, b: Vec2): Double = a.x * b.y - a.y * b.x

private fun angleBetween(a: Vec2, b: Vec2): Double = acos(((a dot b) / (length(a) * length(b))).coerceIn(-1.0, 1.0))

// A corner whose lines turn by less than this, or lie all but in one line, has nothing to round.
private const val STRAIGHT_ENOUGH = 1e-6
private const val PI_LESS = kotlin.math.PI - 1e-6
private const val QUARTER = 4.0
private const val CORNER_AND_ENDS = 3

/** Why a click with the fillet or the chamfer [tool] at [at] made nothing, and what to do instead. */
fun noCorner(at: Vec3, tool: SketchTool) = Problem(
    if (tool == SketchTool.FILLET) Language.spoken.aFilletRoundsACornerWhere() else Language.spoken.aChamferCutsACornerWhere(),
    at = listOf(at),
    remedy = Language.spoken.clickThePointWhereTwoLines(),
)
