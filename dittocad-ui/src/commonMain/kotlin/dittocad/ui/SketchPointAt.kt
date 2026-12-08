package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.lifted
import dittocad.viewport.Camera

/** A point [point] of sketch [sketch], as the pointer finds it on the model out of the sketch. */
data class SketchPointAt(val sketch: FeatureId, val point: SketchPointId)

/**
 * The point of a selected sketch nearest [pixel], within [reach] pixels, as [camera] shows the view [size] pixels: what a
 * click there picks, in place of the region it is in or the model behind it; null where none is that near. Out of an open
 * sketch and an edit context only, as regions are.
 */
fun selectedSketchPointUnder(session: Session, camera: Camera, size: Pair<Int, Int>, pixel: Offset, reach: Float): SketchPointAt? {
    if (session.view.sketch.feature != null || session.view.inContext != null) return null
    return selectedSketches(session).flatMap { sketch ->
        val solved = session.evaluation.sketches[sketch] ?: return@flatMap emptyList()
        solved.geometry.points.mapNotNull { (id, at) ->
            camera.project(lifted(solved.frame, at), size.first, size.second)?.pixel
                ?.let { Offset(it.x.toFloat(), it.y.toFloat()) - pixel }?.getDistance()
                ?.takeIf { it <= reach }?.let { SketchPointAt(sketch, id) to it }
        }
    }.minByOrNull { it.second }?.first
}

/**
 * What [point] clicked picks: that point alone, or with [adding] (Ctrl or Shift) added to the points of its sketch picked
 * and kept beside the faces, edges, vertices and construction picked on the model, or taken out where it was; the last
 * taken out leaves the sketch itself selected.
 */
fun Session.pickSketchPoint(point: SketchPointAt, adding: Boolean) {
    val selection = view.selection
    val held = if (adding) sketchPointsPicked(point.sketch) else emptyList()
    val next = if (point.point in held) held - point.point else held + point.point
    if (!adding) return view.select(Selection.SketchedPoints(point.sketch, next))
    val others = selection.rows.filter { row ->
        (row.picks.each().isNotEmpty() || row.picks.datums.isNotEmpty() || row is Selection.SketchedPoints) &&
            (row as? Selection.SketchedPoints)?.sketch != point.sketch
    }
    val own = if (next.isEmpty()) emptyList() else listOf(Selection.SketchedPoints(point.sketch, next))
    view.select(rowsOf(others + own).takeIf { it != Selection.Empty } ?: Selection.Feature(point.sketch))
}

/** The points of [sketch] the selection picks; none where it picks none of that sketch's. */
fun Session.sketchPointsPicked(sketch: FeatureId): List<SketchPointId> =
    view.selection.rows.filterIsInstance<Selection.SketchedPoints>().firstOrNull { it.sketch == sketch }?.points.orEmpty()

/** [picked] as an edit left it: the points its sketch still has; none left, the sketch itself; the sketch gone, nothing. */
internal fun Session.sketchedPointsStillThere(picked: Selection.SketchedPoints): Selection {
    val now = evaluation.sketches[picked.sketch]?.geometry?.points?.keys
    val kept = picked.points.filter { now != null && it in now }
    return when {
        kept.isNotEmpty() -> picked.copy(points = kept)
        picked.sketch in part.featurePlaces -> Selection.Feature(picked.sketch)
        else -> Selection.Empty
    }
}

/** Sketch points picked in words: "Point of sketch 1", "2 points of sketch 1". */
fun sketchedPointsInWords(session: Session, selection: Selection.SketchedPoints): String {
    val sketch = session.part.featureOrNull(selection.sketch)?.name.orEmpty()
    return if (selection.points.size == 1) Language.spoken.pointOf2(sketch) else Language.spoken.pointsOf(selection.points.size, sketch)
}
