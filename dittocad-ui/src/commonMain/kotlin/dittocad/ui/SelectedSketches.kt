package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.lifted
import dittocad.model.evaluation.loopPoints
import dittocad.viewport.Camera

/**
 * The sketches selected, each with the sketches drawn in it, outside any open sketch: the sketch picked on its own or
 * among other rows. Only these are drawn on the model, whatever is shown or hidden, and only while selected; an open
 * sketch draws itself.
 */
fun selectedSketches(session: Session): List<FeatureId> {
    if (session.view.sketch.feature != null) return emptyList()
    val selected = when (val selection = session.view.selection) {
        is Selection.Feature -> listOf(selection.id)
        is Selection.Regions -> listOf(selection.sketch)
        is Selection.SketchedPoints -> listOf(selection.sketch)
        is Selection.Rows -> selection.rows.mapNotNull {
            (it as? Selection.Feature)?.id ?: (it as? Selection.Regions)?.sketch ?: (it as? Selection.SketchedPoints)?.sketch
        }
        else -> emptyList()
    }.filter { session.part.featureOrNull(it)?.definition is SketchFeature }
    if (selected.isEmpty()) return emptyList()
    // The sketches lying inside those selected, however deep, found by lookup, in the part's order.
    val part = session.part
    return session.rowsInside().withInside(selected.toSet())
        .mapNotNull { id -> part.featurePlaces[id]?.takeIf { part.features[it].definition is SketchFeature } }
        .sorted()
        .map { part.features[it].id }
}

/** The sketches drawn on the model: the [selectedSketches], and the one pointed at in the list under a held press. */
internal fun sketchesDrawn(session: Session): List<FeatureId> =
    (selectedSketches(session) + listOfNotNull(session.view.through?.sketch)).distinct()

/** A sketch curve drawn on the model: the points it runs through in the model's space, and whether it is a construction curve. */
class DrawnCurve(val points: List<Vec3>, val construction: Boolean)

/** The curves of the [sketchesDrawn], each lifted onto its sketch's plane. */
fun selectedSketchCurves(session: Session): List<DrawnCurve> = sketchesDrawn(session).flatMap { feature ->
    val sketch = sketchOf(session, feature) ?: return@flatMap emptyList()
    val solved = session.evaluation.sketches[feature] ?: return@flatMap emptyList()
    sketch.curves.map { curve -> DrawnCurve(curvePoints(curve, solved).map { lifted(solved.frame, it) }, curve.construction) }
}

/** A profile of a selected sketch: the region it is, and the loops round it, outside and holes, in the model's space. */
class DrawnProfile(val region: Input.Region, val loops: List<List<Vec3>>)

/** The profiles of the [sketchesDrawn], each the loops round it lifted onto its sketch's plane (report 494). */
fun selectedSketchProfiles(session: Session): List<DrawnProfile> = sketchesDrawn(session).flatMap { feature ->
    val solved = session.evaluation.sketches[feature] ?: return@flatMap emptyList()
    regionsOf(solved).map { region ->
        val loops = (listOf(region.profile.outer) + region.profile.holes).map { loop -> loopPoints(loop).map { lifted(solved.frame, it) } }
        DrawnProfile(Input.Region(feature, region.name), loops)
    }
}

/** Where [curve] runs on the screen, seen through [camera] in an image [width] by [height] pixels. */
fun onScreen(curve: DrawnCurve, camera: Camera, width: Int, height: Int): List<Offset> =
    curve.points.mapNotNull { point -> camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }

/** The [sketchesDrawn] drawn over the model on their planes, in the picked colour: seen while selected, gone after. */
@Composable
fun SelectedSketchesOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val curves = selectedSketchCurves(session)
    val points = sketchesDrawn(session).flatMap { sketch ->
        session.evaluation.sketches[sketch]?.geometry?.points?.keys.orEmpty().map { SketchPointAt(sketch, it) }
    }
    if (curves.isEmpty() && points.isEmpty()) return
    val profiles = selectedSketchProfiles(session)
    val picked = regionsPicked(session.view.selection)
    val hovered = session.view.regionHovered
    val pointHovered = session.view.sketchPointHovered
    val pointsPicked = session.view.selection.rows.filterIsInstance<Selection.SketchedPoints>()
        .flatMap { picked -> picked.points.map { SketchPointAt(picked.sketch, it) } }
    Canvas(Modifier.fillMaxSize()) {
        val shownPoints = points.mapNotNull { sketchPointOnScreen(session, it, camera(), width, height) }
        val pickedPoints = pointsPicked.mapNotNull { sketchPointOnScreen(session, it, camera(), width, height) }
        val hoveredPoint = pointHovered?.let { sketchPointOnScreen(session, it, camera(), width, height) }
        val dashed = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx()))
        val seen = camera()
        // Its profiles filled faintly, so what it encloses shows as well as its curves; those picked filled as picked
        // faces are, the one under the pointer outlined bold (report 633).
        profiles.forEach { profile ->
            val fill = Path().apply { fillType = PathFillType.EvenOdd }
            profile.loops.map { loop ->
                loop.mapNotNull { seen.project(it, width, height)?.pixel }
            }.filter { it.size > 2 }.forEach { loop ->
                fill.moveTo(loop.first().x.toFloat(), loop.first().y.toFloat())
                loop.drop(1).forEach { fill.lineTo(it.x.toFloat(), it.y.toFloat()) }
                fill.close()
            }
            drawPath(fill, Picked.copy(alpha = if (profile.region in picked) PICKED_ALPHA else PROFILE_ALPHA))
            if (profile.region == hovered) drawPath(fill, Picked, style = Stroke(LIT.toPx()))
        }
        curves.forEach { curve ->
            val screen = onScreen(curve, seen, width, height)
            if (screen.size < 2) return@forEach
            val path = Path().apply {
                moveTo(screen.first().x, screen.first().y)
                screen.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, Picked, style = Stroke(STROKE.toPx(), pathEffect = dashed.takeIf { curve.construction }))
        }
        // Its points shown as small dots, to be picked as construction ways take them: those picked larger, the one under
        // the pointer ringed (CON-03).
        shownPoints.forEach { drawCircle(Picked, POINT.toPx(), it) }
        pickedPoints.forEach { drawCircle(Picked, DOT.toPx(), it) }
        hoveredPoint?.let { drawCircle(Picked, LIT_DOT.toPx(), it, style = Stroke(STROKE.toPx())) }
    }
}

/** Where on the screen [point] of its sketch is, seen through [camera]; null where it is not solved or not in view. */
private fun sketchPointOnScreen(session: Session, point: SketchPointAt, camera: Camera, width: Int, height: Int): Offset? {
    val solved = session.evaluation.sketches[point.sketch] ?: return null
    val at = solved.geometry.points[point.point] ?: return null
    return camera.project(lifted(solved.frame, at), width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
}

private val STROKE = 2.5.dp
private val DASH = 5.dp
private const val PROFILE_ALPHA = 0.18f
private const val PICKED_ALPHA = 0.5f
private val LIT = 4.dp
private val POINT = 2.dp
private val DOT = 4.5.dp
private val LIT_DOT = 7.dp
