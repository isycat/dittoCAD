package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Camera

/**
 * The part's construction planes and lines as the view shows them, over the model, each where it passes the model:
 * a plane as a square about the point of it nearest the model's middle, as wide as the model, faintly filled and
 * outlined; a line through its point across the model, dashed; a ray from its point its one way, with an arrow there.
 * The selected one in the accent, the rest muted.
 */
@Composable
fun DatumsOverlay(session: Session, camera: Camera, width: Int, height: Int) {
    val datums = session.evaluation.datums.filterKeys { id -> session.part.features.any { it.id == id && !it.suppressed } }
    if (datums.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val picked = (session.view.selection as? Selection.Feature)?.id
    val bounds = session.scene.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union)
    val middle = bounds?.center ?: Vec3.ZERO
    val half = bounds?.let { it.size.length * HALF }?.coerceAtLeast(LEAST) ?: LEAST
    val drawn = Drawn(middle, half) { point -> camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
    Canvas(Modifier.fillMaxSize()) {
        datums.forEach { (id, geometry) ->
            val colour = if (id == picked) colors.primary else colors.secondary.copy(alpha = MUTED)
            when (geometry) {
                is DatumGeometry.Plane -> plane(geometry, drawn, colour, id == picked)
                is DatumGeometry.Line -> line(geometry, drawn, colour)
            }
        }
    }
}

/** Where construction geometry is drawn: about the model's [middle], [half] its width each way, at [pixel] on the screen. */
private class Drawn(val middle: Vec3, val half: Double, val pixel: (Vec3) -> Offset?)

private fun DrawScope.plane(plane: DatumGeometry.Plane, drawn: Drawn, colour: Color, picked: Boolean) {
    val normal = plane.frame.z
    val o = drawn.middle - normal * ((drawn.middle - plane.frame.origin) dot normal)
    val (x, y) = plane.frame.x * drawn.half to plane.frame.y * drawn.half
    val corners = listOf(o + x + y, o - x + y, o - x - y, o + x - y).map { drawn.pixel(it) ?: return }
    val outline = Path().apply {
        moveTo(corners.first().x, corners.first().y)
        corners.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(outline, colour.copy(alpha = if (picked) PICKED_FILL else FILL))
    drawPath(outline, colour, style = Stroke(LINE.toPx()))
}

/**
 * A line or ray of [line], [Drawn.half] times [REACH] each way of its point nearest the model's middle, the ray from
 * its own point on, drawn piece by piece so a part behind the eye is left out; its point marked, a ray's way arrowed.
 */
private fun DrawScope.line(line: DatumGeometry.Line, drawn: Drawn, colour: Color) {
    val reach = drawn.half * REACH
    val nearest = (drawn.middle - line.origin) dot line.direction
    val from = if (line.ray) 0.0 else nearest - reach
    val to = maxOf(nearest, 0.0) + reach
    val points = (0..STEPS).map { step -> drawn.pixel(line.origin + line.direction * (from + (to - from) * step / STEPS)) }
    val dash = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx()))
    points.zipWithNext().forEach { (a, b) ->
        if (a != null && b != null) drawLine(colour, a, b, LINE.toPx(), pathEffect = if (line.ray) null else dash)
    }
    val start = drawn.pixel(line.origin) ?: return
    drawCircle(colour, DOT.toPx(), start)
    val ahead = drawn.pixel(line.origin + line.direction)
    if (line.ray && ahead != null && ahead != start) rayArrow(start, ahead, colour)
}

/** The way a ray runs, at its [start] towards [ahead]: an arrow as long on the screen at any zoom. */
private fun DrawScope.rayArrow(start: Offset, ahead: Offset, colour: Color) {
    val along = (ahead - start).let { it / it.getDistance() }
    val tip = start + along * ARROW.toPx()
    val base = tip - along * HEAD.toPx()
    val square = Offset(-along.y, along.x) * (HEAD.toPx() / 2)
    drawPath(
        Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(base.x + square.x, base.y + square.y)
            lineTo(base.x - square.x, base.y - square.y)
            close()
        },
        colour,
    )
}

// How the planes and lines show: as wide as this share of the model's size, and never under so many millimetres;
// muted, filled faintly and a little more when picked; lines this wide, dashed so; a line reaches this many times the
// planes' half each way; drawn in this many pieces.
private const val HALF = 0.6
private const val LEAST = 20.0
private const val MUTED = 0.7f
private const val FILL = 0.05f
private const val PICKED_FILL = 0.12f
private const val REACH = 1.5
private const val STEPS = 48
private val LINE = 1.5.dp
private val DASH = 6.dp
private val DOT = 3.dp
private val ARROW = 28.dp
private val HEAD = 9.dp
