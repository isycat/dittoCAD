package dittocad.ui

import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch

/**
 * What the points picked in an open sketch draw, as two vertices picked on the model offer a line (report 532): two
 * points a line between them, three a circle through them. Each is drawn through the points themselves, so it moves
 * with them.
 */
enum class PointDrawing(private val titleSaid: () -> String, val count: Int, val tool: SketchTool) {
    LINE({ Language.spoken.lineFrom2Points2() }, 2, SketchTool.LINE),
    CIRCLE({ Language.spoken.circleThroughThe3Points() }, ON_A_CIRCLE, SketchTool.CIRCLE_3_POINTS),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

// The fewest points a circle runs through and is fixed by.
private const val ON_A_CIRCLE = 3

/** The points of [picked], in the order picked, where nothing else is picked; null where something else is. */
private fun pointsOf(picked: List<SketchItem>): List<SketchPointId>? =
    picked.takeIf { items -> items.all { it is SketchItem.Point } }?.map { (it as SketchItem.Point).id }?.distinct()

/**
 * [sketch] with [drawing] drawn through the points [picked]; null where they are not that many points alone, where a
 * line already joins the two, or where the three lie in one line.
 */
fun pointDrawn(drawing: PointDrawing, sketch: SketchDefinition, solved: SolvedSketch, picked: List<SketchItem>): SketchDefinition? {
    val points = pointsOf(picked)?.takeIf { it.size == drawing.count } ?: return null
    val placed = points.map { id -> Placed.OnPoint(id, solved.geometry.points[id] ?: return null) }
    return when (drawing) {
        PointDrawing.LINE -> {
            val (a, b) = points
            val joined = sketch.curves.any { it is SketchCurve.Line && setOf(it.start, it.end) == setOf(a, b) }
            if (joined) null else sketch.addingCurve { SketchCurve.Line(it, a, b) }.first
        }
        PointDrawing.CIRCLE -> sketch.withCircleThrough(placed)
    }
}
