package dittocad.ui

import dittocad.drawing.DrawingEvaluator
import dittocad.drawing.DrawnView
import dittocad.drawing.StandardSheet
import dittocad.drawing.ViewFrame
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.model.document.CuttingLine
import dittocad.model.document.DimensionId
import dittocad.model.document.DimensionKind
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.DrawingView
import dittocad.model.document.PartId
import dittocad.model.document.ProjectionAngle
import dittocad.model.document.SheetPoint
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewId
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import dittocad.model.evaluation.evaluateExpression

/** Changes view [view] of drawing [id] by [change]. */
fun Session.changeView(id: DrawingId, view: ViewId, change: (DrawingView) -> DrawingView) =
    changeDrawing(id) { it.updatingView(view, change) }

/** Adds a base view looking along [direction] to drawing [id], below the views it has, and returns its id. */
fun Session.addBaseView(id: DrawingId, direction: ViewDirection): ViewId? {
    val drawing = document.drawings.firstOrNull { it.id == id } ?: return null
    val (width, height) = drawing.sheet
    val (next, view) = drawing.addingView(ViewKind.Base(direction), SheetPoint(width / 2.0, height / 2.0))
    changeDrawing(id) { next }
    return view
}

/**
 * Adds to drawing [id] a view made from [from] as [kind] says, placed beside it on the side the drawing's projection
 * puts it, or, a detail, on its right; returns its id.
 */
fun Session.addViewFrom(id: DrawingId, from: DrawnView, kind: ViewKind): ViewId? {
    val drawing = document.drawings.firstOrNull { it.id == id } ?: return null
    val box = boundsOf(drawing.part) ?: return null
    val (side, size) = when (kind) {
        is ViewKind.Projected -> kind.side to StandardSheet.sizeOf(box, from.frame.projected(kind.side), from.scale)
        is ViewKind.Section -> ViewFrame.sideOf(kind.line, kind.flipped).let { side ->
            side to StandardSheet.sizeOf(box, from.frame.projected(side), from.scale)
        }
        is ViewKind.Detail -> {
            val across =
                2 *
                    (
                        evaluateExpression(kind.radius, resultOf(drawing.part).evaluation.parameters.inScope).valueOrNull()?.value
                            ?: DETAIL_RADIUS
                        ) *
                    from.scale * DrawingEvaluator.DETAIL_ENLARGEMENT
            rightOf(drawing) to Vec2(across, across)
        }
        is ViewKind.Base -> return addBaseView(id, kind.direction)
    }
    val at = StandardSheet.beside(from, side, drawing.projection, size)
    val (next, view) = drawing.addingView(kind, at)
    changeDrawing(id) { next }
    return view
}

/** A section of [from] along an upright line through the part's middle, labelled with the next letter free. */
fun sectionOf(drawing: Drawing, from: ViewId): ViewKind.Section =
    ViewKind.Section(from, CuttingLine.UPRIGHT, label = StandardSheet.nextLabel(drawing))

/** A detail of [from] about [centre], in millimetres of the part from its middle, labelled with the next letter free. */
fun detailOf(drawing: Drawing, from: ViewId, centre: Vec2): ViewKind.Detail =
    ViewKind.Detail(from, SheetPoint(centre.x, centre.y), label = StandardSheet.nextLabel(drawing))

/** Moves view [view] of drawing [id], and every view made from it, by [by] millimetres of paper. */
fun Session.moveView(id: DrawingId, view: ViewId, by: Vec2) = changeDrawing(id) { drawing ->
    val moving = drawing.madeFrom(view)
    drawing.copy(views = drawing.views.map { if (it.id in moving) it.copy(at = SheetPoint(it.at.x + by.x, it.at.y + by.y)) else it })
}

fun Session.removeView(id: DrawingId, view: ViewId) = changeDrawing(id) { it.removingView(view) }

/** The side a view stands on the right of the view it is made from, as [drawing]'s projection places sides. */
private fun rightOf(drawing: Drawing): ViewSide = if (drawing.projection == ProjectionAngle.FIRST) ViewSide.LEFT else ViewSide.RIGHT

// A detail's radius, in millimetres, where its own cannot be worked out, only to place it.
private const val DETAIL_RADIUS = 10.0
