package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.GridLook
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.GridShown
import dittocad.viewport.GroundField
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.tan

/**
 * A grid's lines about [apart] pixels apart and [lineWidth] wide, in [line], its X axis in [xAxis], its Y axis in
 * [yAxis], scaled by [opacity] (0 to 1, [GridLook.OPACITY] by default) through [GridLook].
 */
data class GridStyle(
    val apart: Float,
    val lineWidth: Float,
    val line: Color,
    val xAxis: Color,
    val yAxis: Color,
    val opacity: Float = GridLook.OPACITY,
)

/**
 * The grids of one view, frame after frame. A grid's lines depend only on where its lattice starts, how far apart its
 * lines are, its style and where the view stands, so they are made when one of those changes and are the same list
 * until then; a frame that only moves the camera within a cell makes no lines. A frame asks nothing of the model: the
 * grid is a few sums on the camera ([linesMade] counts the lists made).
 */
internal class Grids {
    private var made: Pair<Lattice, List<GridLine>>? = null

    private var carried = Transform.IDENTITY to Transform.IDENTITY
    private var viewFrame = Transform.IDENTITY
    private var viewInverse = Transform.IDENTITY
    private var lastShown: GridShown? = null

    /** How many times a view frame was inverted to carry the grid into it: counted, never timed. */
    var inversesMade = 0
        private set

    /** How the world's frame is carried into [frame], kept while the frame stays the same. */
    fun drawnFrom(frame: Transform): Transform {
        if (frame != viewFrame) {
            viewFrame = frame
            viewInverse = frame.inverse()
            carried = viewInverse to frame
            inversesMade++
        }
        return viewInverse
    }

    // How what is drawn is carried onto the world's ground, found once for each way the world is carried there.
    private fun toGround(drawnFrom: Transform): Transform {
        if (carried.first != drawnFrom) {
            carried = drawnFrom to drawnFrom.inverse()
            inversesMade++
        }
        return carried.second
    }

    /** How many lists of lines this has made. */
    var linesMade = 0
        private set

    /**
     * The grid [framing] shows, in [style], lying on the world's ground with its axes on the world's X and Y: [framing]'s
     * camera is the view's in the world's frame ([PartView.worldCamera]), and the lines are carried into the frame the
     * model is drawn in by [drawnFrom] (the world's frame into it) alone, as the model's camera is.
     *
     * Its spacing goes by [Camera.gridDistance] in both perspective and parallel views, so turning, panning, looking at
     * another depth or locking face-on never changes it.
     *
     * In a [field] it shows round the parts, in [RINGS] rings of ever coarser lines centred on the foot of the target
     * on the ground, so tilting the camera never changes a ground spot's ring fade. With none it is one ring of lines,
     * falling with the square of how far they are from the ground right under the camera.
     */
    fun of(framing: Framing, style: GridStyle, field: GroundField?, drawnFrom: Transform = Transform.IDENTITY): GridLines? {
        if (GridLook.strong(style.opacity) <= 0f) return null
        val (camera, _, height) = framing
        val point = if (field == null) camera.eye else camera.target
        val centre = Vec3(point.x, point.y, 0.0)
        val step = gridStep(camera, height, style.apart)
        val start = Vec3(floor(centre.x / step) * step, floor(centre.y / step) * step, 0.0)
        val rings = if (field == null) 1 else RINGS
        val cached = made
        val lines = if (cached != null && cached.first.matches(start, step, style, drawnFrom, rings)) {
            cached.second
        } else {
            val lattice = Lattice(start, step, style, drawnFrom, rings)
            linesOf(lattice).also {
                made = lattice to it
                linesMade++
            }
        }
        val shown = field?.let { groundField ->
            val ground = toGround(drawnFrom)
            lastShown?.takeIf { it.field === groundField && it.ground == ground }
                ?: GridShown(groundField, ground).also { lastShown = it }
        }
        return GridLines(lines, drawnFrom.point(centre), step * LINES, style.lineWidth, shown)
    }
}

/**
 * Where a grid's lattice starts on the world's ground ([start]), how far apart its lines are, its style, how the world
 * is carried to where the model is drawn ([drawnFrom]), and in how many [rings] they lie: all its lines depend on.
 */
private data class Lattice(val start: Vec3, val step: Double, val style: GridStyle, val drawnFrom: Transform, val rings: Int) {
    fun matches(start: Vec3, step: Double, style: GridStyle, drawnFrom: Transform, rings: Int): Boolean =
        this.start == start && this.step == step && this.style == style && this.drawnFrom == drawnFrom && this.rings == rings
}

/** Each ring's lines, the first's first: a ring's lattice starts where the first's does, to its own spacing. */
private fun linesOf(lattice: Lattice): List<GridLine> = (0 until lattice.rings).flatMap { level ->
    val spread = GridLines.RING.toDouble().pow(level)
    val step = lattice.step * spread

    // The first ring's start, to whole steps of this ring's: as the centre itself is, a step of the first ring being a
    // whole share of this ring's.
    fun to(at: Double) = floor((at / lattice.step).roundToLong().toDouble() / spread) * step
    ringOf(Vec3(to(lattice.start.x), to(lattice.start.y), 0.0), step, lattice.style, lattice.drawnFrom, level)
}

private fun ringOf(start: Vec3, step: Double, style: GridStyle, drawnFrom: Transform, level: Int): List<GridLine> {
    val (x0, y0) = start.x to start.y
    val strong = style.line.copy(alpha = GridLook.strong(style.opacity)).toArgb()
    val thin = style.line.copy(alpha = GridLook.thin(style.opacity)).toArgb()
    val axisAlpha = GridLook.axis(style.opacity)
    val xAxis = style.xAxis.copy(alpha = axisAlpha).toArgb()
    val yAxis = style.yAxis.copy(alpha = axisAlpha).toArgb()
    val reach = step * LINES

    // A point of the world's ground, where the model is drawn.
    fun at(x: Double, y: Double) = drawnFrom.point(Vec3(x, y, 0.0))

    // A line of constant x, then one of constant y: an axis in its colour, every fifth stronger, the rest faint.
    fun colour(at: Double, axis: Int, index: Int): Int = when {
        abs(at) < step / 2 -> axis
        index.mod(MAJOR) == 0 -> strong
        else -> thin
    }
    return (-LINES..LINES).flatMap { k ->
        val (x, y) = x0 + k * step to y0 + k * step
        listOf(
            GridLine(at(x, y0 - reach), at(x, y0 + reach), colour(x, yAxis, k + (x0 / step).roundToInt()), level),
            GridLine(at(x0 - reach, y), at(x0 + reach, y), colour(y, xAxis, k + (y0 / step).roundToInt()), level),
        )
    }
}

/**
 * How far apart the grid's lines are, a round number of the unit lengths are shown in, about [apart] pixels on a view
 * [height] pixels tall at [camera]'s [Camera.gridDistance].
 */
internal fun gridStep(camera: Camera, height: Int, apart: Float): Double {
    val perPixel = 2.0 * tan(camera.fieldOfView / 2) * camera.gridDistance / height
    return roundStep((apart * perPixel).toFloat())
}

/** The round step, 1, 2 or 5 times a power of ten of the unit lengths are shown in, nearest above [millimetres]. */
private fun roundStep(millimetres: Float): Double {
    val unit = Units.millimetresPerLength
    val inUnits = (millimetres / unit).coerceAtLeast(MIN_STEP)
    val decade = 10.0.pow(floor(log10(inUnits)))
    val factor = when {
        decade >= inUnits -> 1.0
        STEP_TWO * decade >= inUnits -> STEP_TWO
        STEP_FIVE * decade >= inUnits -> STEP_FIVE
        else -> STEP_TEN
    }
    return factor * decade * unit
}

// The grid's lines, about this far apart on the screen; this many either side of the middle; every this many stronger.
internal val GRID_PIXELS = 28.dp
private const val LINES = 80
private const val MAJOR = 5
internal val GRID_LINE = 1.dp

// The rings a grid is drawn in, the last reaching a hundred times as far as the first: so it reaches the ground far off
// however close the spacing is, and the same for every view, so turning makes no lines.
private const val RINGS = 3
private const val MIN_STEP = 1e-6
private const val STEP_TWO = 2.0
private const val STEP_FIVE = 5.0
private const val STEP_TEN = 10.0
