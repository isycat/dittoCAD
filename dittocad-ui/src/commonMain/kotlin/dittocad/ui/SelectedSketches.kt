package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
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
        is Selection.Rows -> selection.rows.filterIsInstance<Selection.Feature>().map { it.id }
        else -> emptyList()
    }.filter { session.part.featureOrNull(it)?.definition is SketchFeature }
    val features = session.part.features
    val inside = generateSequence(selected.toSet()) { reached ->
        val next = reached + features.filter { (it.definition as? SketchFeature)?.sketch?.parent in reached }.map { it.id }
        next.takeIf { it.size > reached.size }
    }.last()
    return features.map { it.id }.filter { it in inside }
}

/** A sketch curve drawn on the model: the points it runs through in the model's space, and whether it is a construction curve. */
class DrawnCurve(val points: List<Vec3>, val construction: Boolean)

/** The curves of the [selectedSketches], each lifted onto its sketch's plane. */
fun selectedSketchCurves(session: Session): List<DrawnCurve> = selectedSketches(session).flatMap { feature ->
    val sketch = sketchOf(session, feature) ?: return@flatMap emptyList()
    val solved = session.evaluation.sketches[feature] ?: return@flatMap emptyList()
    sketch.curves.map { curve -> DrawnCurve(curvePoints(curve, solved).map { lifted(solved.frame, it) }, curve.construction) }
}

/** Where [curve] runs on the screen, seen through [camera] in an image [width] by [height] pixels. */
fun onScreen(curve: DrawnCurve, camera: Camera, width: Int, height: Int): List<Offset> =
    curve.points.mapNotNull { point -> camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }

/** The [selectedSketches] drawn over the model on their planes, in the picked colour: seen while selected, gone after. */
@Composable
fun SelectedSketchesOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val curves = selectedSketchCurves(session)
    if (curves.isEmpty()) return
    Canvas(Modifier.fillMaxSize()) {
        val dashed = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx()))
        val seen = camera()
        curves.forEach { curve ->
            val screen = onScreen(curve, seen, width, height)
            if (screen.size < 2) return@forEach
            val path = Path().apply {
                moveTo(screen.first().x, screen.first().y)
                screen.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(path, Picked, style = Stroke(STROKE.toPx(), pathEffect = dashed.takeIf { curve.construction }))
        }
    }
}

private val STROKE = 2.5.dp
private val DASH = 5.dp
