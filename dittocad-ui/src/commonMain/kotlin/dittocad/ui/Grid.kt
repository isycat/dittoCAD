package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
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
fun DrawScope.drawGrid(camera: Camera, style: GridStyle) {
    val (width, height) = size.width.roundToInt().coerceAtLeast(1) to size.height.roundToInt().coerceAtLeast(1)
    val grid = gridOf(Framing(camera, width, height), style) ?: return
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    grid.lines.forEach { segment(it, grid, ::pixel) }
}

/** A grid's lines about [apart] pixels apart and [lineWidth] wide, in [line], its X axis in [xAxis], its Y axis in [yAxis]. */
data class GridStyle(val apart: Float, val lineWidth: Float, val line: Color, val xAxis: Color, val yAxis: Color)

/** The grid [framing] shows, in [style]; null where the view's target is behind the eye. */
internal fun gridOf(framing: Framing, style: GridStyle): GridLines? = Grids().of(framing, style)

/**
 * The grids of one view, frame after frame. A grid's lines depend only on where its lattice starts, how far apart its
 * lines are and its style, so they are made when one of those changes and are the same list until then; a frame that
 * only moves the camera within a cell makes no lines.
 */
internal class Grids {
    private var made: Pair<Lattice, List<GridLine>>? = null

    /** The grid [framing] shows, in [style]; null where the view's target is behind the eye. */
    fun of(framing: Framing, style: GridStyle): GridLines? {
        val (camera, width, height) = framing
        val ray = camera.ray(width / 2.0, height / 2.0, width, height)
        val meets = ray.direction.z.takeIf { abs(it) > GRAZING }?.let { -ray.origin.z / it }?.takeIf { it >= ray.from }
        val centre = meets?.let { ray.origin + ray.direction * it } ?: Vec3(camera.target.x, camera.target.y, 0.0)
        val step = gridStep(camera, width, height, style.apart) ?: return null
        val lattice = Lattice(floor(centre.x / step) * step, floor(centre.y / step) * step, step, style)
        val lines = made?.takeIf { it.first == lattice }?.second ?: linesOf(lattice).also { made = lattice to it }
        return GridLines(lines, centre, step * LINES, style.lineWidth)
    }
}

/** Where a grid's lattice starts ([x0], [y0]), how far apart its lines are, and its style: all its lines depend on. */
private data class Lattice(val x0: Double, val y0: Double, val step: Double, val style: GridStyle)

private fun linesOf(lattice: Lattice): List<GridLine> {
    val (x0, y0, step, style) = lattice
    val (line, xAxis, yAxis) = Triple(style.line, style.xAxis, style.yAxis)
    val reach = step * LINES

    // A line of constant x, then one of constant y: an axis in its colour, every fifth stronger, the rest faint.
    fun colour(at: Double, axis: Color, index: Int): Int = when {
        abs(at) < step / 2 -> axis
        index.mod(MAJOR) == 0 -> line.copy(alpha = MAJOR_ALPHA)
        else -> line.copy(alpha = MINOR_ALPHA)
    }.toArgb()
    return (-LINES..LINES).flatMap { k ->
        val (x, y) = x0 + k * step to y0 + k * step
        listOf(
            GridLine(Vec3(x, y0 - reach, 0.0), Vec3(x, y0 + reach, 0.0), colour(x, yAxis, k + (x0 / step).roundToInt())),
            GridLine(Vec3(x0 - reach, y, 0.0), Vec3(x0 + reach, y, 0.0), colour(y, xAxis, k + (y0 / step).roundToInt())),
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

/** [line] of [grid] in pieces, each drawn where both its ends are in front of the eye, as faded as the grid is there. */
private fun DrawScope.segment(line: GridLine, grid: GridLines, pixel: (Vec3) -> Offset?) {
    val colour = Color(line.argb)
    val places = (0..PIECES).map { line.from + (line.to - line.from) * (it.toDouble() / PIECES) }
    places.zipWithNext().forEach { (a, b) ->
        val (start, end) = pixel(a) to pixel(b)
        val fade = grid.fadeAt((a + b) * HALF)
        if (start != null && end != null && fade > 0f) drawLine(colour.copy(alpha = colour.alpha * fade), start, end, grid.width)
    }
}

/** The round step, 1, 2 or 5 times a power of ten of the unit lengths are shown in, nearest above [millimetres]. */
private fun roundStep(millimetres: Float): Double {
    val unit = Units.millimetresPerLength
    val inUnits = (millimetres / unit).coerceAtLeast(MIN_STEP)
    val decade = 10.0.pow(floor(log10(inUnits)))
    val nice = listOf(1.0, 2.0, 5.0, 10.0).first { it * decade >= inUnits } * decade
    return nice * unit
}

// The grid's lines, about this far apart on the screen; this many either side of the middle; every this many stronger.
internal val GRID_PIXELS = 28.dp
private const val LINES = 80
private const val MAJOR = 5
private const val MINOR_ALPHA = 0.16f
private const val MAJOR_ALPHA = 0.32f
internal val GRID_LINE = 1.dp

// Each line is drawn in this many pieces, so one running behind the eye still shows where it is in front.
private const val PIECES = 24
private const val HALF = 0.5
private const val GRAZING = 1e-9
private const val MIN_STEP = 1e-6
