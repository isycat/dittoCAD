package dittocad.ui

import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch

/**
 * [this] sketch with [corner] cut off [distance] back along each line, written as [written]: each line ends there, a
 * line across joins the two ends, and the corner stays as a construction point the two construction legs run to, held
 * on their lines and of one length, that length a dimension. Null where the cut does not fit: past a line's far end.
 */
fun SketchDefinition.chamfered(solved: SolvedSketch, corner: FilletCorner, distance: Double, written: String): SketchDefinition? {
    val points = solved.geometry.points
    val at = points.getValue(corner.corner)
    val towardsFirst = points.getValue(corner.first.far(corner.corner)) - at
    val towardsSecond = points.getValue(corner.second.far(corner.corner)) - at
    if (distance <= 0.0 || distance >= towardsFirst.length || distance >= towardsSecond.length) return null
    val cutFirst = at + towardsFirst * (distance / towardsFirst.length)
    val cutSecond = at + towardsSecond * (distance / towardsSecond.length)
    val (withFirst, onFirst) = addingPoint(cutFirst.x, cutFirst.y)
    val (withSecond, onSecond) = withFirst.addingPoint(cutSecond.x, cutSecond.y)
    val (withCut, _) = withSecond.addingCurve { SketchCurve.Line(it, onFirst, onSecond) }
    val (withLegA, legA) = withCut.addingCurve { SketchCurve.Line(it, corner.corner, onFirst, construction = true) }
    val (withLegs, legB) = withLegA.addingCurve { SketchCurve.Line(it, corner.corner, onSecond, construction = true) }
    val moved = withLegs.copy(
        curves = withLegs.curves.map { curve ->
            when (curve.id) {
                corner.first.id -> corner.first.endingAt(corner.corner, onFirst)
                corner.second.id -> corner.second.endingAt(corner.corner, onSecond)
                else -> curve
            }
        },
    )
    return moved
        .constrained(SketchConstraint.Collinear(corner.first.id, legA))
        .constrained(SketchConstraint.Collinear(corner.second.id, legB))
        .constrained(SketchConstraint.Equal(legA, legB))
        .constrained(SketchConstraint.Distance(corner.corner, onFirst, written))
}

/** [this] line with its end at [corner] moved to [point]. */
private fun SketchCurve.Line.endingAt(corner: dittocad.model.document.SketchPointId, point: dittocad.model.document.SketchPointId) =
    if (start == corner) copy(start = point) else copy(end = point)

/** How far back a chamfer starts at [corner]: a quarter of the shorter line, so it always fits. */
fun startingChamfer(solved: SolvedSketch, corner: FilletCorner): Double {
    val at = solved.geometry.points.getValue(corner.corner)
    return listOf(corner.first, corner.second).minOf { (solved.geometry.points.getValue(it.far(corner.corner)) - at).length } / QUARTER
}

private const val QUARTER = 4.0
