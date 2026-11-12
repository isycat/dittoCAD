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

/** What a new drawing is called, before a number where the name is taken. */
const val DRAWING_NAME = "Drawing"

/** The box the volumes of [part] lie in, as last evaluated; null where it has none. */
fun Session.boundsOf(part: PartId): Aabb? =
    resultOf(part).evaluation.bodies.values.filterNot { it.isEmpty }.map { it.bounds }.reduceOrNull(Aabb::union)

/**
 * Adds a drawing of the part being edited, its standard views laid out at the largest standard scale they fit at, or
 * none where the part has no volume yet; returns its id.
 */
fun Session.addDrawing(): DrawingId {
    val (added, id) = document.addingDrawing(freeName(DRAWING_NAME, document.drawings.map { it.name }), active)
    val laid = boundsOf(active)?.let { box -> added.updatingDrawing(id) { StandardSheet.laidOut(it, box.max - box.min) } } ?: added
    changeDocument(laid)
    return id
}

/** Changes drawing [id] by [change], as one edit. */
fun Session.changeDrawing(id: DrawingId, change: (Drawing) -> Drawing) {
    if (document.drawings.any { it.id == id }) changeDocument(document.updatingDrawing(id, change))
}

fun Session.removeDrawing(id: DrawingId) = changeDocument(document.removingDrawing(id))

/** Drawing [id] as last made from its part, and laid out on its sheet; null until it is made, or while no tab shows it. */
fun Session.drawn(id: DrawingId): Session.MadeDrawing? = drawingsMade[id]

/** Adds a dimension measuring [kind] on [view] of drawing [id]. */
fun Session.addDimension(id: DrawingId, view: ViewId, kind: DimensionKind) = changeDrawing(id) { it.addingDimension(view, kind).first }

fun Session.removeDimension(id: DrawingId, dimension: DimensionId) = changeDrawing(id) { it.removingDimension(dimension) }

/** Changes dimension [dimension] of drawing [id] by [change]. */
fun Session.changeDimension(id: DrawingId, dimension: DimensionId, change: (DimensionKind) -> DimensionKind) =
    changeDrawing(id) { drawing -> drawing.updatingDimension(dimension) { it.copy(kind = change(it.kind)) } }

/** Starts or stops making drawing [id] with each evaluation, as its tab opens or closes. */
fun Session.showDrawing(id: DrawingId, shown: Boolean) {
    drawingsShown = if (shown) drawingsShown + id else drawingsShown - id
}
