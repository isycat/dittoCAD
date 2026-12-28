package dittocad.ui

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchCut
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.document.splitLine
import dittocad.model.document.withPieces
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.splineOf
import kotlin.math.PI

/** Where a split parts [curve]: at [place] along it, the point [at]. */
class SplitPlace(val curve: SketchCurveId, val place: Double, val at: Vec2)

/** Where a split of [curve] nearest [at] parts it, as [solved] has the sketch; null where it is not there, or at its end. */
fun splitPlace(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, at: Vec2): SplitPlace? {
    val shape = sketch.curvesById[curve]?.let { Shape.of(it, solved) } ?: return null
    val place = shape.placeOf(at).takeIf { it in shape.inside }?.let(shape::halfway) ?: return null
    return SplitPlace(curve, place, shape.pointAt(place))
}

/**
 * [this] sketch with the curve [split] parts made two that meet at a new point there, with its very shape: a line two
 * in one line, an arc two arcs of its circle, a circle two halves, the other half's end across from the split, a
 * spline two of its stretches; its constraints kept on the pieces as a trim keeps them.
 */
fun SketchDefinition.split(solved: SolvedSketch, split: SplitPlace): SketchDefinition {
    val curve = curvesById[split.curve] ?: return this
    val shape = Shape.of(curve, solved) ?: return this
    val placeOf = { id: SketchPointId -> shape.placeOf(solved.geometry.points.getValue(id)) }
    fun atSplit() = addingPoint(split.at.x, split.at.y)
    val (left, pieces) = when (curve) {
        is SketchCurve.Line -> return splitLine(curve, split.at, split.place, placeOf)
        is SketchCurve.Arc -> atSplit().let { (withPoint, point) ->
            withPoint.arcs(curve, listOf(curve.start to point, point to curve.end))
        }
        is SketchCurve.Circle -> shape.pointAt(split.place + PI).let { across ->
            val (withPoint, point) = atSplit()
            val (withAcross, other) = withPoint.addingPoint(across.x, across.y)
            withAcross.arcs(curve, listOf(point to other, other to point))
        }
        is SketchCurve.Spline -> (shape as Shape.Bent).spline.let { whole ->
            val (withPoint, point) = atSplit()
            withPoint.splines(
                curve,
                listOf(Triple(curve.start, point, whole.from to split.place), Triple(point, curve.end, split.place to whole.to)),
                whole,
            )
        }
        is EquationCurve -> return this
    }
    return left.withPieces(curve, pieces, SketchCut.SPLIT) { id ->
        val place = placeOf(id)
        if (shape is Shape.Round) {
            if (((place - split.place) % (2 * PI) + 2 * PI) % (2 * PI) < PI) pieces.first() else pieces.last()
        } else if (place <= split.place) {
            pieces.first()
        } else {
            pieces.last()
        }
    }
}

/** What an extend of a curve does: lengthens it, or says why it cannot and what to do instead. */
sealed interface Extension {
    /**
     * [curve]'s end [end] moved on along its way [to] where [by] crosses it, held there, or on [onto], the point of the
     * sketch there, as one with it; a spline's new [piece] of its whole shape, or a spline of its own shape its new [shape].
     */
    class To(
        val curve: SketchCurveId,
        val end: SketchPointId,
        val to: Vec2,
        val by: SketchCurveId?,
        val piece: List<Double>?,
        val onto: SketchPointId? = null,
        val shape: BSplineCurve? = null,
    ) : Extension

    class Refused(val why: String, val remedy: String) : Extension
}

/**
 * How an extend of [curve] at [at] lengthens it, as [solved] has the sketch: its end nearer [at] on along its line, its
 * circle or the whole shape of the edge or offset it is a piece of, to where the next curve crosses that way; a piece
 * of a shape nothing crosses, to the shape's end. Null where the curve is not there.
 */
fun extension(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, at: Vec2): Extension? {
    val drawn = sketch.curvesById[curve] ?: return null
    val ends = endsOf(drawn) ?: return Extension.Refused(
        "$NOT_EXTENDED: ${if (drawn is SketchCurve.Circle) "a circle has no end" else "a formula draws it"}",
        if (drawn is SketchCurve.Circle) Language.spoken.splitItFirstThenExtendA() else Language.spoken.changeItsFormulaInstead(),
    )
    return reach(sketch, solved, drawn, ends, at)
}

/** The ends of [curve] an extend can move, start then end; null for a curve with none. */
private fun endsOf(curve: SketchCurve): Pair<SketchPointId, SketchPointId>? = when (curve) {
    is SketchCurve.Line -> curve.start to curve.end
    is SketchCurve.Arc -> curve.start to curve.end
    is SketchCurve.Spline -> curve.start to curve.end
    is SketchCurve.Circle, is EquationCurve -> null
}

/** The extend of [curve], its [ends] these, from the one nearer [at]; refused where that end is joined to another curve. */
private fun reach(
    sketch: SketchDefinition,
    solved: SolvedSketch,
    curve: SketchCurve,
    ends: Pair<SketchPointId, SketchPointId>,
    at: Vec2,
): Extension? {
    val (start, end) = listOf(ends.first, ends.second).map { solved.geometry.points[it] ?: return null }
    val atEnd = at.distanceTo(end) < at.distanceTo(start)
    val own = (curve as? SketchCurve.Spline)?.takeIf { it.id !in solved.geometry.wholes }?.let { solved.geometry.splines[it.id] }
    val ending = Ending(if (atEnd) ends.second else ends.first, start, end, atEnd, own)
    if (sketch.curves.any { it.id != curve.id && ending.moving in it.points }) {
        return Extension.Refused(Language.spoken.thatEndIsJoinedToAnother(NOT_EXTENDED), Language.spoken.clickNearerItsFreeEndOr())
    }
    val way = own?.let { Shape.Bent(it.extendedTo(it.to + (it.to - it.from) * RUN_ON).extendedTo(it.from - (it.to - it.from) * RUN_ON)) }
        ?: wayOn(curve, solved) ?: return null
    return along(sketch, solved, curve.id, way, ending)
}

/**
 * Which end of a curve, from [start] to [end], an extend moves: [moving], its end where [atEnd], else its start; [own]
 * the curve's shape where it is a spline of its own shape, run on past its end.
 */
private class Ending(val moving: SketchPointId, val start: Vec2, val end: Vec2, val atEnd: Boolean, val own: BSplineCurve?)

/**
 * The extend of [curve] along its [way] on past [ending], to the nearest crossing on, or the end of a spline's whole
 * shape; a spline of its own shape, to the nearest crossing on its run on, its new shape that much more of it.
 */
private fun along(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, way: Shape, ending: Ending): Extension {
    val own = ending.own
    val from = way.placeOf(if (ending.atEnd) ending.end else ending.start)
    val other = way.placeOf(if (ending.atEnd) ending.start else ending.end)
    val onward = { place: Double ->
        if (way is Shape.Turning) onwardTurning(way, place, ending.atEnd) else (place - from) * if (from >= other) 1.0 else -1.0
    }
    val next = crossingsOf(sketch, solved, curve, way).filter { onward(it.place) > (way.inside.endInclusive - way.inside.start) * GONE }
        .minByOrNull { onward(it.place) }
    val whole = (way as? Shape.Bent)?.spline
    val to = next?.place ?: whole?.takeIf { own == null }?.let { if (from > other) it.to else it.from }
        ?: return Extension.Refused(Language.spoken.noCurveCrossesItsWayOn(NOT_EXTENDED), Language.spoken.drawTheCurveItShouldReach())
    val piece = whole?.takeIf { own == null }?.let {
        if (ending.atEnd) listOf(way.placeOf(ending.start), to) else listOf(to, way.placeOf(ending.end))
    }
    val shape = own?.let { if (ending.atEnd) whole?.between(it.from, to) else whole?.between(to, it.to) }
    val reached = next?.at ?: way.pointAt(to)
    return Extension.To(curve, ending.moving, reached, next?.by, piece, pointAt(sketch, solved, curve, reached, ending), shape)
}

/** The point of [sketch], not [curve]'s, standing where [reached] is, as a corner the extend of [ending] lands on; null where none does. */
private fun pointAt(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, reached: Vec2, ending: Ending): SketchPointId? {
    val own = sketch.curvesById[curve]?.points.orEmpty().toSet()
    val near = ending.start.distanceTo(ending.end) * SAME_POINT
    return solved.geometry.points.filter { (id, at) -> id !in own && id != SketchPointId.ORIGIN && at.distanceTo(reached) <= near }
        .minByOrNull { (_, at) -> at.distanceTo(reached) }?.key
}

/**
 * The constraints of [this] sketch that hold [extension]'s end where it was, and so go with the extend: a fix of the end,
 * a dimension from it, and a line's length held equal to another's.
 */
fun SketchDefinition.heldAgainst(extension: Extension.To): List<SketchConstraint> {
    val line = curvesById[extension.curve] is SketchCurve.Line
    return constraints.filter { constraint ->
        when (constraint) {
            is SketchConstraint.Fixed -> constraint.point == extension.end
            is SketchConstraint.Distance -> extension.end in listOf(constraint.a, constraint.b)
            is SketchConstraint.HorizontalDistance -> extension.end in listOf(constraint.a, constraint.b)
            is SketchConstraint.VerticalDistance -> extension.end in listOf(constraint.a, constraint.b)
            is SketchConstraint.Equal -> line && extension.curve in listOf(constraint.a, constraint.b)
            else -> false
        }
    }
}

/** What the heads-up place says of an extend that took [dropped] off, as [heldAgainst] finds them; null where it took none. */
fun extendDropped(dropped: List<SketchConstraint>): String? = dropped.takeIf { it.isNotEmpty() }?.let { held ->
    val names = held.map {
        when (it) {
            is SketchConstraint.Fixed -> Language.spoken.fix()
            is SketchConstraint.Equal -> Language.spoken.equal()
            else -> "dimension"
        }
    }.distinct()
    "${SketchTool.EXTEND.title}, without the ${names.joinToString(" and ")} that held its end"
}

/**
 * [this] sketch with [extension]'s end moved on to where it reaches, held on the curve it reaches or one with the point
 * there; what held the end where it was ([heldAgainst]) taken off.
 */
fun SketchDefinition.extended(extension: Extension.To): SketchDefinition {
    val dropped = heldAgainst(extension).toSet()
    val moved = copy(
        points = points.map { if (it.id == extension.end) it.copy(x = extension.to.x, y = extension.to.y) else it },
        constraints = constraints.filterNot { it in dropped },
        curves = curves.map { curve ->
            when {
                curve !is SketchCurve.Spline || curve.id != extension.curve -> curve
                extension.piece != null -> curve.copy(piece = extension.piece)
                extension.shape != null -> splineOf(curve.id, curve.start, curve.end, extension.shape, curve.construction)
                else -> curve
            }
        },
    )
    val held = extension.onto?.let { SketchConstraint.Coincident(extension.end, it) }
        ?: extension.by?.let { SketchConstraint.OnCurve(extension.end, it) }
    return held?.let(moved::constrained) ?: moved
}

/** The way on of [curve] past its ends: its whole line, its whole circle, or the whole shape of the edge or offset a spline is a piece of. */
private fun wayOn(curve: SketchCurve, solved: SolvedSketch): Shape? = when (curve) {
    is SketchCurve.Spline -> solved.geometry.wholes[curve.id]?.let(Shape::Bent)
    else -> Shape.of(curve, solved)
}

/** How far on past an arc's end, the end where [atEnd], else its start, the angle [place] from its start is. */
private fun onwardTurning(arc: Shape.Turning, place: Double, atEnd: Boolean): Double = if (place <= arc.sweep) {
    -1.0
} else if (atEnd) {
    place - arc.sweep
} else {
    2 * PI - place
}

/** Where every other curve of [sketch] crosses the whole way [way] of [curve], within that other curve. */
private fun crossingsOf(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, way: Shape): List<Cut> =
    sketch.curves.filter { it.id != curve }.flatMap { other ->
        val them = Shape.of(other, solved) ?: return@flatMap emptyList()
        way.meetings(them).filter(them::near).map { Cut(way.placeOf(it), it, other.id, null) }
    }

internal val NOT_EXTENDED: String get() = Language.spoken.thatCurveWasNotExtended()

// A spline of its own shape runs on past each end as far again as its own parameters run, for an extend to find what it reaches.
private const val RUN_ON = 1.0

// A point this near where an extend lands, as a share of the curve's length, is the corner it lands on.
private const val SAME_POINT = 1e-6

// A crossing this little on past an end, as a share of the curve, is at the end, so not one to reach.
private const val GONE = 1e-6

/** Why a split at [at] was not made, there being no curve there where [none], else at the curve's end; and what to do instead. */
fun notSplit(at: Vec3, none: Boolean) = Problem(
    if (none) Language.spoken.thereIsNoCurveThereTo() else Language.spoken.thatCurveWasNotSplitThat(),
    at = listOf(at),
    remedy = if (none) Language.spoken.clickOnACurveWhereIt() else Language.spoken.clickInsideTheCurveAwayFrom(),
)

/** Why an extend at [at] was not made, there being no curve there; and what to do instead. */
fun noCurveToExtend(at: Vec3) =
    Problem(Language.spoken.thereIsNoCurveThereTo2(), at = listOf(at), remedy = Language.spoken.clickOnACurveNearThe())

/** Why [refused] was not made, at [at]. */
fun notExtended(refused: Extension.Refused, at: Vec3) = Problem(refused.why, at = listOf(at), remedy = refused.remedy)
