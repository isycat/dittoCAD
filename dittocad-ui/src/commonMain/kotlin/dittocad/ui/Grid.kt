package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Transform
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
import kotlin.math.tan

/** A grid's lines about [apart] pixels apart and [lineWidth] wide, in [line], its X axis in [xAxis], its Y axis in [yAxis]. */
data class GridStyle(val apart: Float, val lineWidth: Float, val line: Color, val xAxis: Color, val yAxis: Color)

/**
 * The grids of one view, frame after frame. A grid's lines depend only on where its lattice starts, how far apart its
 * lines are, its style and where the view stands, so they are made when one of those changes and are the same list
 * until then; a frame that only moves the camera within a cell makes no lines. A frame asks nothing of the model: the
 * grid is a few sums on the camera ([linesMade] counts the lists made).
 */
internal class Grids {
    private var made: Pair<Lattice, List<GridLine>>? = null

    /** How many lists of lines this has made. */
    var linesMade = 0
        private set

    /**
     * The grid [framing] shows, in [style], lying on the world's ground with its axes on the world's X and Y, the model
     * drawn from [frame] (where the view stands, [viewFrame]): the camera looks at what is drawn, so the grid is carried
     * there by [frame] undone. Drawn in the frame itself, the grid lay on the ground of the part first in an assembly:
     * through Support Wabeco's middle, and turned with the RC buggy's first part once it loaded (2026-11-20).
     *
     * Its spacing hangs only on how far the camera is from the ground along the line of sight through the middle of the
     * view ([groundDepth]), so turning about where that line meets the ground keeps it, and the same view, however it
     * was come to, has the same grid. It fades from where that line meets the ground, or, looking up, the eye's foot.
     */
    fun of(framing: Framing, style: GridStyle, frame: Transform = Transform.IDENTITY): GridLines {
        val (camera, width, height) = framing
        val ray = camera.ray(width / 2.0, height / 2.0, width, height)
        val (origin, direction) = frame.point(ray.origin) to frame.direction(ray.direction)
        val meets = direction.z.takeIf { abs(it) > GRAZING }?.let { -origin.z / it }?.takeIf { it >= ray.from }
        val centre = meets?.let { origin + direction * it } ?: Vec3(origin.x, origin.y, 0.0)
        val step = gridStep(camera, height, style.apart, groundDepth(origin, direction))
        val drawnFrom = frame.inverse()
        val lattice = Lattice(Vec3(floor(centre.x / step) * step, floor(centre.y / step) * step, 0.0), step, style, drawnFrom)
        val lines = made?.takeIf { it.first == lattice }?.second ?: linesOf(lattice).also {
            made = lattice to it
            linesMade++
        }
        return GridLines(lines, drawnFrom.point(centre), step * LINES, style.lineWidth)
    }
}

/**
 * How far from the ground the line of sight through [origin] along unit [direction] runs, in the world: to where it
 * meets the ground, ahead or, looking up, behind. A line nearly level counts as tilted [LEVEL] off level, so the
 * spacing grows smoothly to a bound there rather than without end.
 */
internal fun groundDepth(origin: Vec3, direction: Vec3): Double = abs(origin.z) / maxOf(abs(direction.z), LEVEL)

/**
 * Where a grid's lattice starts on the world's ground ([start]), how far apart its lines are, its style, and how the
 * world is carried to where the model is drawn ([drawnFrom]): all its lines depend on.
 */
private data class Lattice(val start: Vec3, val step: Double, val style: GridStyle, val drawnFrom: Transform)

private fun linesOf(lattice: Lattice): List<GridLine> {
    val (start, step, style, drawnFrom) = lattice
    val (x0, y0) = start.x to start.y
    val (line, xAxis, yAxis) = Triple(style.line, style.xAxis, style.yAxis)
    val reach = step * LINES

    // A point of the world's ground, where the model is drawn.
    fun at(x: Double, y: Double) = drawnFrom.point(Vec3(x, y, 0.0))

    // A line of constant x, then one of constant y: an axis in its colour, every fifth stronger, the rest faint.
    fun colour(at: Double, axis: Color, index: Int): Int = when {
        abs(at) < step / 2 -> axis
        index.mod(MAJOR) == 0 -> line.copy(alpha = MAJOR_ALPHA)
        else -> line.copy(alpha = MINOR_ALPHA)
    }.toArgb()
    return (-LINES..LINES).flatMap { k ->
        val (x, y) = x0 + k * step to y0 + k * step
        listOf(
            GridLine(at(x, y0 - reach), at(x, y0 + reach), colour(x, yAxis, k + (x0 / step).roundToInt())),
            GridLine(at(x0 - reach, y), at(x0 + reach, y), colour(y, xAxis, k + (y0 / step).roundToInt())),
        )
    }
}

/**
 * How far apart the grid's lines are, a round number of the unit lengths are shown in, about [apart] pixels on a view
 * [height] pixels tall as [camera] shows what is [depth] away along its line of sight; a parallel view as its size says.
 */
internal fun gridStep(camera: Camera, height: Int, apart: Float, depth: Double): Double {
    val seen = if (camera.orthographic) camera.distance else depth
    val perPixel = 2.0 * tan(camera.fieldOfView / 2) * seen / height
    return roundStep((apart * perPixel).toFloat())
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
private const val GRAZING = 1e-9

// How far off level, as the sine of the angle, a line of sight is taken as tilted at least: about a degree.
private const val LEVEL = 0.02
private const val MIN_STEP = 1e-6
