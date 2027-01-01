package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.SketchState
import com.isycat.compose.ditto.sketchCurve
import com.isycat.compose.ditto.sketchPoint
import com.isycat.compose.ditto.sketchPreview
import dittocad.kernel.math.Vec2
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.lifted
import dittocad.viewport.Annotation
import dittocad.viewport.Camera

/** Where the image being scaled lies as it is drawn now; null with no such tool open. */
internal fun Session.scaledPlane(): DatumGeometry.Plane? = view.images.scaling?.let { evaluation.datums[it.image] as? DatumGeometry.Plane }

/** The spot of the image being scaled that [at] shows in a view of [size] through [camera]; null where its plane is not seen there. */
internal fun Session.scaleSpot(at: Offset, camera: Camera, size: Pair<Int, Int>): Vec2? = scaledPlane()?.let { plane ->
    onPlane(camera, plane.frame, Vec2(at.x.toDouble(), at.y.toDouble()), size.first, size.second)
        ?.let { it * (1 / checkNotNull(plane.image).width) }
}

/** Where a spot of the image drawn as [plane] shows in a view of [size] through [camera]. */
private fun onScreen(spot: Vec2, plane: DatumGeometry.Plane, camera: Camera, size: Pair<Int, Int>): Offset? =
    camera.project(lifted(plane.frame, spot * checkNotNull(plane.image).width), size.first, size.second)?.pixel
        ?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

/** How far on the screen a spot of the image being scaled is from [at], in a view of [size] through [camera]. */
internal fun Session.scaleSpotAway(at: Offset, camera: Camera, size: Pair<Int, Int>): (Vec2) -> Float? = { spot ->
    scaledPlane()?.let { onScreen(spot, it, camera, size) }?.let { (it - at).getDistance() }
}

/** The line's length as it is given, or as it measures with the image as it is drawn now. */
internal fun Session.scaleLineLength(): String? {
    val tool = view.images.scaling ?: return null
    val (from, to) = tool.line ?: return null
    return tool.length ?: scaledPlane()?.let { startingSize(from.distanceTo(to) * checkNotNull(it.image).width) }
}

/** The line while its end follows the pointer, dimensioned as a sketch's line being drawn is; null else. */
internal fun Session.scaleLineDrawn(): Annotation? {
    val tool = view.images.scaling?.takeIf { it.end == null } ?: return null
    val (from, to) = scaleLineEnds() ?: return null
    val text = tool.typing?.current?.ifBlank { null } ?: Units.onModel.length(from.distanceTo(to))
    return Annotation.Span(from, to, null, text)
}

/** The line once drawn, its length set off beside it to type into, and what typing one does; null before. */
internal fun Session.scaleLineSize(): SizesSeen? {
    val tool = view.images.scaling?.takeIf { it.end != null } ?: return null
    val plane = scaledPlane() ?: return null
    val (from, to) = tool.line ?: return null
    val (start, end) = scaleLineEnds() ?: return null
    val written = scaleLineLength() ?: return null
    val label = evaluateExpression(written, evaluation.parameters.inScope).valueOrNull()?.let { sizeLabel(written, it) } ?: written
    val span = Annotation.Span(start, end, aside(plane.frame, from, to, Vec2(0.0, 0.0)), label)
    val length = DrivenSize(Language.spoken.length(), written, span, key = SCALE_LINE)
    return SizesSeen(listOf(length), { _, typed -> scaleLineTo(typed) }, emptyList())
}

private fun Session.scaleLineEnds() = scaledPlane()?.let { plane ->
    val wide = checkNotNull(plane.image).width
    view.images.scaling?.line?.let { (from, to) -> lifted(plane.frame, from * wide) to lifted(plane.frame, to * wide) }
}

/** The line drawn on the image, as the sketch's line tool draws one: dashed to the pointer, then solid between its ends. */
@Composable
internal fun ScaleLineOverlay(session: Session, camera: () -> Camera, width: Int, height: Int) {
    val tool = session.view.images.scaling ?: return
    val colors = Ditto.colors
    Canvas(Modifier.fillMaxSize()) {
        val plane = session.scaledPlane() ?: return@Canvas
        val ends = tool.line?.toList()?.mapNotNull { onScreen(it, plane, camera(), width to height) }.orEmpty()
        if (tool.end == null) {
            sketchPreview(ends, colors)
        } else {
            sketchCurve(ends, colors, SketchState.FREE)
            ends.forEach { sketchPoint(it, colors, SketchState.FREE) }
        }
    }
}

/** The key of the line's length among the sizes on the model. */
internal const val SCALE_LINE = "scale-line"
