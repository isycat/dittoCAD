package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A grid on the XY plane round where the view's centre meets it, under the model: lines a round number of the unit
 * lengths are shown in apart, about [GRID_PIXELS] on the screen at the depth of the view's target, as [gridStep] has
 * it, every fifth stronger, fading out towards its edge, the X and Y axes in their colours.
 */
fun DrawScope.drawGrid(camera: Camera, line: Color, xAxis: Color, yAxis: Color) {
    val (width, height) = size.width.roundToInt().coerceAtLeast(1) to size.height.roundToInt().coerceAtLeast(1)
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val ray = camera.ray(width / 2.0, height / 2.0, width, height)
    val meets = ray.direction.z.takeIf { abs(it) > GRAZING }?.let { -ray.origin.z / it }?.takeIf { it >= ray.from }
    val centre = meets?.let { ray.origin + ray.direction * it } ?: Vec3(camera.target.x, camera.target.y, 0.0)
    val step = gridStep(camera, width, height, GRID_PIXELS.toPx()) ?: return
    val (x0, y0) = floor(centre.x / step) * step to floor(centre.y / step) * step
    val reach = step * LINES
    for (k in -LINES..LINES) {
        val fade = 1f

        // A line of constant x, then one of constant y: an axis in its colour, every fifth stronger, the rest faint.
        fun colour(at: Double, axis: Color, index: Int): Color = when {
            abs(at) < step / 2 -> axis
            index.mod(MAJOR) == 0 -> line.copy(alpha = MAJOR_ALPHA * fade)
            else -> line.copy(alpha = MINOR_ALPHA * fade)
        }
        val (x, y) = x0 + k * step to y0 + k * step
        segment(
            Vec3(x, y0 - reach, 0.0),
            Vec3(x, y0 + reach, 0.0),
            colour(x, yAxis, k + (x0 / step).roundToInt()),
            Fade(centre, reach),
            ::pixel,
        )
        segment(
            Vec3(x0 - reach, y, 0.0),
            Vec3(x0 + reach, y, 0.0),
            colour(y, xAxis, k + (y0 / step).roundToInt()),
            Fade(centre, reach),
            ::pixel,
        )
    }
}

/**
 * How far apart the grid's lines are, a round number of the unit lengths are shown in, about [apart] pixels on a
 * [width] by [height] screen as [camera] shows what is as far away as its target: so the zoom sets it, and panning,
 * which moves the target without bringing it nearer, never does. Null where the target is behind the eye.
 */
internal fun gridStep(camera: Camera, width: Int, height: Int, apart: Float): Double? {
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val foot = pixel(camera.target) ?: return null
    val perMillimetre = pixel(camera.target + camera.right)?.let { (it - foot).getDistance() }?.takeIf { it > 0f } ?: return null
    return roundStep(apart / perMillimetre)
}

/**
 * The line from [from] to [to] in [colour], in pieces, each drawn where both its ends are in front of the eye, fading
 * smoothly to nothing as it gets [Fade.reach] from [Fade.centre].
 */
private fun DrawScope.segment(from: Vec3, to: Vec3, colour: Color, fading: Fade, pixel: (Vec3) -> Offset?) {
    val places = (0..PIECES).map { from + (to - from) * (it.toDouble() / PIECES) }
    places.zipWithNext().forEach { (a, b) ->
        val (start, end) = pixel(a) to pixel(b)
        val far = ((((a + b) * HALF) - fading.centre).length / fading.reach).coerceIn(0.0, 1.0).toFloat()
        // Smooth at both ends: full near the middle, nothing at the edge.
        val left = 1f - far
        val fade = left * left * (1 + 2 * (1 - left))
        if (start != null && end != null && fade > 0f) drawLine(colour.copy(alpha = colour.alpha * fade), start, end, GRID_LINE.toPx())
    }
}

/** Where the grid is full, its [centre], and how far from it it has faded to nothing, [reach]. */
private class Fade(val centre: Vec3, val reach: Double)

/** The round step, 1, 2 or 5 times a power of ten of the unit lengths are shown in, nearest above [millimetres]. */
private fun roundStep(millimetres: Float): Double {
    val unit = Units.millimetresPerLength
    val inUnits = (millimetres / unit).coerceAtLeast(MIN_STEP)
    val decade = 10.0.pow(floor(log10(inUnits)))
    val nice = listOf(1.0, 2.0, 5.0, 10.0).first { it * decade >= inUnits } * decade
    return nice * unit
}

// The grid's lines, about this far apart on the screen; this many either side of the middle; every this many stronger.
private val GRID_PIXELS = 28.dp
private const val LINES = 80
private const val MAJOR = 5
private const val MINOR_ALPHA = 0.16f
private const val MAJOR_ALPHA = 0.32f
private val GRID_LINE = 1.dp

// Each line is drawn in this many pieces, so one running behind the eye still shows where it is in front.
private const val PIECES = 24
private const val HALF = 0.5
private const val GRAZING = 1e-9
private const val MIN_STEP = 1e-6
