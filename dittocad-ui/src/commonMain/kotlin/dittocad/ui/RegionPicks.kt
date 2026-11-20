package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.viewport.Camera

/**
 * The sketches whose regions a click on the model picks: those [selectedSketches] draws, the sketch whose regions are
 * picked first. Out of an open sketch and an edit context only, where a click means something else.
 */
private fun regionSketches(session: Session): List<FeatureId> {
    if (session.view.sketch.feature != null || session.view.inContext != null) return emptyList()
    val picked = session.view.selection.rows.filterIsInstance<Selection.Regions>().firstOrNull()?.sketch
    return (listOfNotNull(picked) + selectedSketches(session)).distinct()
}

/**
 * The region of a selected sketch under [pixel], as [camera] shows the view [size] pixels: what a click there picks, in
 * place of the model behind it (report 633); null where it is in none.
 */
fun selectedRegionUnder(session: Session, camera: Camera, size: Pair<Int, Int>, pixel: Offset): Input.Region? =
    regionSketches(session).firstNotNullOfOrNull { sketch ->
        val solved = session.evaluation.sketches[sketch] ?: return@firstNotNullOfOrNull null
        onPlane(camera, solved.frame, Vec2(pixel.x.toDouble(), pixel.y.toDouble()), size.first, size.second)
            ?.let { regionAt(solved, it) }?.let { Input.Region(sketch, it) }
    }

/**
 * What [region] clicked picks: that region alone, or with [adding] (Ctrl or Shift) added to the regions of its sketch
 * picked, or taken out where it was; the last taken out leaves the sketch itself selected.
 */
fun Session.pickRegion(region: Input.Region, adding: Boolean) {
    val held = if (adding) {
        view.selection.rows.filterIsInstance<Selection.Regions>().firstOrNull {
            it.sketch == region.sketch
        }?.regions.orEmpty()
    } else {
        emptyList()
    }
    val next = if (region.region in held) held - region.region else held + region.region
    // With Ctrl, the other profiles picked and the faces and edges beside them stay picked with it (owner, 2026-11-20).
    view.select(if (adding) withRegions(view.selection, region.sketch, next) else Selection.Regions(region.sketch, next))
}

/** The regions of [sketch] the selection picks, as a sweep takes them; none where it picks none of that sketch's. */
fun Session.regionsPicked(sketch: FeatureId): List<String> =
    view.selection.rows.filterIsInstance<Selection.Regions>().firstOrNull { it.sketch == sketch }?.regions.orEmpty()

/** [picked] as an edit left it: the regions its sketch still has; none left, the sketch itself; the sketch gone, nothing. */
internal fun Session.regionsStillThere(picked: Selection.Regions): Selection {
    val now = evaluation.sketches[picked.sketch]?.let(::regionsOf)?.map { it.name }
    val kept = picked.regions.filter { now != null && it in now }
    return when {
        kept.isNotEmpty() -> picked.copy(regions = kept)
        part.features.any { it.id == picked.sketch } -> Selection.Feature(picked.sketch)
        else -> Selection.Empty
    }
}
