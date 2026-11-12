package dittocad.ui

import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature

/**
 * Everything in the edit context open, picked together (report 341): in a sketch, its points and curves; elsewhere,
 * every row the elements panel lists at the level being edited. False where there is nothing to pick.
 */
fun Session.selectAll(): Boolean = view.sketch.feature?.let(::pickAllIn) ?: selectAllRows()

/** Every point and curve of the sketch [sketch] picked; false where it has none. */
private fun Session.pickAllIn(sketch: FeatureId): Boolean {
    val drawn = (part.featureOrNull(sketch)?.definition as? SketchFeature)?.sketch
    val items = drawn?.let { it.points.map { point -> SketchItem.Point(point.id) } + it.curves.map { curve -> SketchItem.Curve(curve.id) } }
    if (items.isNullOrEmpty()) return false
    view.sketch.picked = items
    return true
}

/** Every row listed at the level being edited, selected together; false where there is none. */
private fun Session.selectAllRows(): Boolean {
    val rows = listed(view.editing)
    val all = rows.singleOrNull() ?: rows.takeIf { it.size > 1 }?.let(Selection::Rows) ?: return false
    view.select(all)
    return true
}
