package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** How far a press on the view cube has been pulled while it is held, and whether that carries it: past [deadZone]. */
private class Pull(private val deadZone: Float) {
    private var pulled: Offset? = null
    private var carried = false

    fun press() {
        pulled = Offset.Zero
        carried = false
    }

    /** Pulled [by] more: how far in all, where that carries the cube; null where it is not held or not carried. */
    fun by(by: Offset): Offset? {
        val now = pulled?.plus(by) ?: return null
        pulled = now
        carried = carried || now.getDistance() > deadZone
        return now.takeIf { carried }
    }

    /** Let go after a last pull [by], which carries it with [carry] where it was carried: whether it was. */
    fun release(by: Offset, carry: Carry?): Boolean {
        val last = by(by)
        if (last != null) carry?.carry?.invoke(last)
        return carried.also {
            pulled = null
            carried = false
        }
    }
}

/** Marks the view cube. */
const val VIEW_CUBE = "view-cube"

/** A view a cube's face, edge or corner stands for: the direction it looks from, each axis -1, 0 or 1. */
data class CubeView(val x: Int, val y: Int, val z: Int) {
    operator fun plus(other: CubeView) = CubeView(x + other.x, y + other.y, z + other.z)

    operator fun times(scale: Int) = CubeView(x * scale, y * scale, z * scale)

    operator fun minus(other: CubeView) = CubeView(x - other.x, y - other.y, z - other.z)

    val direction: Vec3 get() = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
}

/**
 * The camera's orientation as a cube seen the way the model is: each face named, each face, edge and corner a view
 * to turn to, and the model's X, Y and Z axes from the cube's corner at the origin, in red, green and blue with their
 * letters; a line shows faintly where the cube hides it, and a letter the cube hides is hidden. The part of the cube
 * under the pointer lights, on every face it spans, and a click [turns] to it, or to the opposite view where the view
 * already looks from it. While the pointer is over the cube's area, two curved arrows by its top right [spins] the view
 * a quarter turn about the vertical, the way each points.
 */
@Composable
fun ViewCube(
    cameraOf: () -> Camera,
    turns: (CubeView) -> Unit,
    spins: (Int) -> Unit,
    modifier: Modifier = Modifier,
    carrying: Carry? = null,
) {
    SideEffect { PanelWork.seen("ViewCube") }
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    var hovered by remember { mutableStateOf<CubeView?>(null) }
    var inside by remember { mutableStateOf(false) }
    var spinHovered by remember { mutableStateOf<CubeSpin?>(null) }
    // The camera read where it is drawn and pointed at, never where it is composed: a turn of the view only draws again.
    val seen by rememberUpdatedState(cameraOf)
    val carries by rememberUpdatedState(carrying)
    val input = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            // How far the pointer has been pulled since it was pressed, while it is; and whether that carries the cube.
            val pull = Pull(CARRY_DEAD_ZONE.toPx())
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.first()
                val (width, height) = size.width.toFloat() to size.height.toFloat()
                val spin = spinAt(change.position, width, height, shown = inside || event.type == PointerEventType.Enter)
                val view = if (spin == null) viewAt(seen(), change.position, width, height) else null
                when (event.type) {
                    PointerEventType.Press -> pull.press()
                    PointerEventType.Move, PointerEventType.Enter -> {
                        inside = true
                        hovered = view
                        spinHovered = spin
                    }
                    PointerEventType.Exit -> {
                        inside = false
                        hovered = null
                        spinHovered = null
                    }
                    PointerEventType.Release -> when {
                        // Where it is let go counts too: the last stretch may come with the release.
                        pull.release(change.positionChange(), carries) -> carries?.letGo?.invoke()
                        spin != null -> spins(spin.quarters(seen()))
                        view != null -> turns(lookFrom(seen(), view))
                    }
                }
                // Pulled past the dead zone while pressed, it is carried, whatever the event: a quick pull outruns it.
                val carry = carries
                val far = if (event.type == PointerEventType.Press) null else pull.by(change.positionChange())
                if (carry != null && far != null) {
                    change.consume()
                    hovered = null
                    carry.carry(far)
                }
            }
        }
    }
    // Its words measured once, not on each frame it is drawn: how legible a face's name is goes on as it is drawn.
    val letterLayouts = remember(measurer, style, colors) {
        AXES.map { (_, colour, letter) -> measurer.measure(letter, style.copy(color = colour, shadow = halo(colors.surface))) }
    }
    val faceLayouts = remember(measurer, style, colors) {
        FACES.associateWith { measurer.measure(it.label, style.copy(color = colors.onSurfaceVariant)) }
    }
    // The faces' outlines and the lit cell drawn into the same two paths every frame, not two new ones a face.
    val paths = remember { Path() to Path() }
    Canvas(modifier.size(CUBE_SIZE).testTag(VIEW_CUBE).semantics { contentDescription = "view cube" }.then(input)) {
        val camera = seen()
        // The camera's turn worked out once a frame, not for each of the hundred or so points drawn.
        val sight = CubeSight(camera, size)

        // Each axis's letter where the cube is in front of it goes first, for the cube to cover. Asked axis by axis, in
        // loops rather than lists: a frame of the view turning makes next to nothing to collect.
        fun letter(index: Int, behind: Boolean) {
            val direction = AXES[index].first
            if (hiddenAlong(direction, AXIS_LENGTH + LETTER_GAP, sight.facing) != behind) return
            val layout = letterLayouts[index]
            drawText(
                layout,
                topLeft =
                sight.along(direction, AXIS_LENGTH + LETTER_GAP) - Offset(layout.size.width / 2f, layout.size.height / 2f),
            )
        }
        for (index in AXES.indices) letter(index, behind = true)
        for (face in FACES) {
            if ((face.outward dot sight.facing) <= FACING) continue
            val quad = face.onScreen(sight)
            // The face in one, and over it only the cell the pointer lights: its nine cells are one colour otherwise.
            val outline = quad.outline(paths.first)
            drawPath(outline, colors.surfaceContainerHighest)
            hovered?.let { lit -> CELLS.firstOrNull { (column, row) -> face.viewOf(column, row) == lit } }?.let { (column, row) ->
                drawPath(quad.cell(column, row, paths.second), colors.primary.copy(alpha = LIT))
            }
            drawPath(outline, colors.outline, style = Stroke(EDGE.toPx()))
            val layout = faceLayouts.getValue(face)
            withTransform({ transform(quad.labelMatrix(layout.size.width.toFloat(), layout.size.height.toFloat())) }) {
                drawText(layout, alpha = colors.onSurfaceVariant.alpha * face.legibility(sight.facing))
            }
        }
        // Over the cube, fainter where the cube is in front of it, so every axis shows from any side: each stretch
        // the cube hides or not drawn as one line.
        for ((direction, colour, _) in AXES) {
            axisStretches(direction, sight.facing) { from, to, faint ->
                drawLine(
                    colour.copy(alpha = if (faint) BEHIND else 1f),
                    sight.along(direction, from),
                    sight.along(direction, to),
                    AXIS.toPx(),
                )
            }
        }
        for (index in AXES.indices) letter(index, behind = false)
        if (inside) {
            CubeSpin.entries.forEach { spin ->
                val colour = if (spin == spinHovered) colors.primary else colors.onSurfaceVariant.copy(alpha = SPIN_ALPHA)
                drawSpin(spin, colour, SPIN_STROKE.toPx(), SPIN_HEAD.toPx())
            }
        }
    }
}

/** The view a click on [view] turns to: [view] itself, or the view opposite where [camera] already looks from it. */
internal fun lookFrom(camera: Camera, view: CubeView): CubeView =
    if ((camera.facing dot view.direction.normalized()) >= 1 - ALREADY) view * -1 else view

/**
 * The curved arrows by the cube's top right, each an arc round the cube between two angles, in degrees anticlockwise
 * from the right, with its head at [to]; the view turns the way it points, [onScreen] anticlockwise or not, and the
 * model on the screen the other way, as the cube does (owner report 159).
 */
enum class CubeSpin(val from: Float, val to: Float, val onScreen: Int) {
    ANTICLOCKWISE(SPIN_MIDDLE + SPIN_GAP, SPIN_MIDDLE + SPIN_GAP + SPIN_SWEEP, 1),
    CLOCKWISE(SPIN_MIDDLE - SPIN_GAP, SPIN_MIDDLE - SPIN_GAP - SPIN_SWEEP, -1),
    ;

    /**
     * The quarter turns about the vertical, as [Camera.spun] takes them, that turn the view this way as [camera] sees
     * it: seen from below, the vertical's turns look the other way round.
     */
    fun quarters(camera: Camera): Int = if (camera.facing.z < 0) -onScreen else onScreen
}

/** The arrow under [at] on a cube drawn [width] by [height] pixels, where the arrows are [shown]; null elsewhere. */
internal fun spinAt(at: Offset, width: Float, height: Float, shown: Boolean): CubeSpin? {
    if (!shown) return null
    val half = minOf(width, height) / 2
    val from = at - Offset(width / 2, height / 2)
    if (abs(from.getDistance() / half - SPIN_RADIUS) > SPIN_REACH) return null
    val angle = (atan2(-from.y, from.x) * DEGREES).toFloat()
    return CubeSpin.entries.firstOrNull { spin -> angle in minOf(spin.from, spin.to) - SPIN_SLACK..maxOf(spin.from, spin.to) + SPIN_SLACK }
}

/** Where the arrows' arc is at [degrees], in a drawing of [size]. */
private fun spinPoint(size: Size, degrees: Float): Offset {
    val radians = degrees / DEGREES.toFloat()
    val radius = size.minDimension / 2 * SPIN_RADIUS
    return Offset(size.width / 2 + radius * cos(radians), size.height / 2 - radius * sin(radians))
}

/** Draws [spin] in [colour]: its arc, [stroke] wide, and its head, [head] long, pointing on round the arc. */
private fun DrawScope.drawSpin(spin: CubeSpin, colour: Color, stroke: Float, head: Float) {
    val points = (0..SPIN_STEPS).map { spinPoint(size, spin.from + (spin.to - spin.from) * it / SPIN_STEPS) }
    points.zipWithNext().forEach { (a, b) -> drawLine(colour, a, b, stroke, cap = StrokeCap.Round) }
    val tip = points.last()
    val along = (tip - points[points.size - 2]).let { it / it.getDistance() }
    val square = Offset(-along.y, along.x) * (head * HEAD_WIDTH)
    val base = tip - along * (head / 2)
    drawPath(polygon(listOf(tip + along * (head / 2), base + square, base - square)), colour)
}

/** Whether the cube hides ([x], [y], [z]), in its own units, from a view from [facing]: the way to the viewer runs through it. */
private fun hidden(x: Double, y: Double, z: Double, facing: Vec3): Boolean {
    var near = 0.0
    var far = Double.POSITIVE_INFINITY
    // Axis by axis, read one at a time: pairs of them boxed each, for each of the hundred points a frame asks after.
    for (axis in 0 until 3) {
        val at = when (axis) {
            0 -> x
            1 -> y
            else -> z
        }
        val along = facing.along(axis)
        if (abs(along) < ALONG_FACE) {
            if (abs(at) >= INSIDE) return false
        } else {
            val a = (-INSIDE - at) / along
            val b = (INSIDE - at) / along
            near = max(near, minOf(a, b))
            far = minOf(far, max(a, b))
        }
    }
    return near < far
}

/** A face of the cube: its outward [normal], and the directions its label reads [right] and [up] along. */
private class CubeFace(val normal: CubeView, val right: CubeView, val up: CubeView, val label: String) {
    // Its outward way and its label's corners, in the cube's units, made once rather than each frame it is drawn.
    val outward = normal.direction
    private val topLeft = (normal - right + up).direction
    private val topRight = (normal + right + up).direction
    private val bottomLeft = (normal - right - up).direction

    /** The view the cell in [column] and [row] stands for, counting from the label's top left: a corner, an edge or the face. */
    fun viewOf(column: Int, row: Int): CubeView = normal + right * (column - 1) + up * (1 - row)

    fun legibility(facing: Vec3): Float = (outward dot facing).toFloat().times(LEGIBILITY).coerceIn(0f, 1f)

    fun onScreen(sight: CubeSight): Quad {
        val origin = sight.point(topLeft)
        return Quad(origin, sight.point(topRight) - origin, sight.point(bottomLeft) - origin)
    }
}

/** A face as drawn: its label's top-left corner, and the screen vectors along its label's width and down its height. */
private class Quad(val origin: Offset, val across: Offset, val down: Offset) {
    fun at(u: Float, v: Float): Offset = origin + across * u + down * v

    /** The face's outline, drawn into [path]. */
    fun outline(path: Path): Path = quadIn(path, at(0f, 0f), at(1f, 0f), at(1f, 1f), at(0f, 1f))

    /** The cell in [column] and [row], drawn into [path]. */
    fun cell(column: Int, row: Int, path: Path): Path {
        val (u0, u1) = BANDS[column]
        val (v0, v1) = BANDS[row]
        return quadIn(path, at(u0, v0), at(u1, v0), at(u1, v1), at(u0, v1))
    }

    /** Where [point] falls on the face, as fractions of its width and height, or null off it or seen edge-on. */
    fun fractionsAt(point: Offset): Pair<Float, Float>? {
        val determinant = across.x * down.y - across.y * down.x
        if (abs(determinant) < EDGE_ON) return null
        val from = point - origin
        val u = (from.x * down.y - from.y * down.x) / determinant
        val v = (across.x * from.y - across.y * from.x) / determinant
        return (u to v).takeIf { u in 0f..1f && v in 0f..1f }
    }

    /** Draws a label [width] by [height] pixels in the face's middle, as if printed on it. */
    fun labelMatrix(width: Float, height: Float): Matrix {
        val perUnit = max(width / TEXT_WIDTH, height / TEXT_HEIGHT)
        val corner = at(HALF - width / perUnit / 2, HALF - height / perUnit / 2)
        return Matrix().apply {
            values[Matrix.ScaleX] = across.x / perUnit
            values[Matrix.SkewY] = across.y / perUnit
            values[Matrix.SkewX] = down.x / perUnit
            values[Matrix.ScaleY] = down.y / perUnit
            values[Matrix.TranslateX] = corner.x
            values[Matrix.TranslateY] = corner.y
        }
    }
}

/** How [camera] turns the cube in an image of [size]: its ways right, up and towards the viewer, worked out once. */
private class CubeSight(camera: Camera, size: Size) {
    val facing = camera.facing
    private val right = camera.right
    private val up = camera.up
    private val centre = Offset(size.width / 2, size.height / 2)
    private val scale = size.minDimension / 2 / sqrt(3f) * CUBE_FILL

    /** Where [p], in the cube's own units (the cube from -1 to 1), is drawn. */
    fun point(p: Vec3): Offset = point(p.x, p.y, p.z)

    /** Where the point [by] along [direction] from the cube's corner is drawn: worked out without a point made. */
    fun along(direction: Vec3, by: Double): Offset =
        point(CORNER.x + direction.x * by, CORNER.y + direction.y * by, CORNER.z + direction.z * by)

    private fun point(x: Double, y: Double, z: Double): Offset {
        val across = x * right.x + y * right.y + z * right.z
        val upward = x * up.x + y * up.y + z * up.z
        return Offset(centre.x + across.toFloat() * scale, centre.y - upward.toFloat() * scale)
    }
}

/**
 * The axis along [direction] from the cube's corner, in [AXIS_STEPS] steps, as runs of steps the cube hides from a view
 * from [facing] or not, each handed to [each]: from and to, in the cube's units along it, and whether hidden.
 */
private inline fun axisStretches(direction: Vec3, facing: Vec3, each: (from: Double, to: Double, hidden: Boolean) -> Unit) {
    var start = 0.0
    val half = AXIS_LENGTH / AXIS_STEPS / 2
    var hiding = hiddenAlong(direction, half, facing)
    for (step in 1 until AXIS_STEPS) {
        val from = step * AXIS_LENGTH / AXIS_STEPS
        val faint = hiddenAlong(direction, from + half, facing)
        if (faint != hiding) {
            each(start, from, hiding)
            start = from
            hiding = faint
        }
    }
    each(start, AXIS_LENGTH, hiding)
}

/** Whether the cube hides the point [by] along [direction] from its corner: asked in its parts, so no point is made. */
private fun hiddenAlong(direction: Vec3, by: Double, facing: Vec3) =
    hidden(CORNER.x + direction.x * by, CORNER.y + direction.y * by, CORNER.z + direction.z * by, facing)

private fun Vec3.along(axis: Int): Double = when (axis) {
    0 -> x
    1 -> y
    else -> z
}

/** [path] made the quadrilateral [a], [b], [c], [d], whatever it held before. */
private fun quadIn(path: Path, a: Offset, b: Offset, c: Offset, d: Offset): Path = path.apply {
    rewind()
    moveTo(a.x, a.y)
    lineTo(b.x, b.y)
    lineTo(c.x, c.y)
    lineTo(d.x, d.y)
    close()
}

private fun polygon(corners: List<Offset>) = Path().apply {
    moveTo(corners.first().x, corners.first().y)
    corners.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}

private fun visibleFaces(facing: Vec3): List<CubeFace> = FACES.filter { (it.outward dot facing) > FACING }

/** The view under [at] on a cube drawn [width] by [height] pixels, or null where no face is. */
internal fun viewAt(camera: Camera, at: Offset, width: Float, height: Float): CubeView? =
    CubeSight(camera, Size(width, height)).let { sight ->
        visibleFaces(sight.facing).firstNotNullOfOrNull { face ->
            face.onScreen(sight).fractionsAt(at)?.let { (u, v) -> face.viewOf(band(u), band(v)) }
        }
    }

private fun band(fraction: Float): Int = BANDS.indexOfFirst { (from, to) -> fraction in from..to }.coerceAtLeast(0)

private val FACES = listOf(
    CubeFace(CubeView(0, -1, 0), CubeView(1, 0, 0), CubeView(0, 0, 1), "Front"),
    CubeFace(CubeView(0, 1, 0), CubeView(-1, 0, 0), CubeView(0, 0, 1), "Back"),
    CubeFace(CubeView(1, 0, 0), CubeView(0, 1, 0), CubeView(0, 0, 1), "Right"),
    CubeFace(CubeView(-1, 0, 0), CubeView(0, -1, 0), CubeView(0, 0, 1), "Left"),
    CubeFace(CubeView(0, 0, 1), CubeView(1, 0, 0), CubeView(0, 1, 0), "Top"),
    CubeFace(CubeView(0, 0, -1), CubeView(1, 0, 0), CubeView(0, -1, 0), "Bottom"),
)

// A face's edge bands, each this fraction of its width; between them, the face itself.
private const val BAND = 0.22f
private val BANDS = listOf(0f to BAND, BAND to 1 - BAND, 1 - BAND to 1f)
private val CELLS = (0..2).flatMap { column -> (0..2).map { row -> column to row } }

internal val CUBE_SIZE = 120.dp
private val EDGE = 1.dp

// How much of the image the cube spans, leaving room around it for the axes and their letters.
internal const val CUBE_FILL = 0.7f

// The model's axes' colours, wherever an axis is drawn.
internal val X_AXIS = Color(0xFFE5534B)
internal val Y_AXIS = Color(0xFF57AB5A)
internal val Z_AXIS = Color(0xFF539BF5)

// The axes: from the cube's corner at the origin, each its direction, colour and letter, and how far they run.
private val CORNER = Vec3(-1.0, -1.0, -1.0)
private val AXES = listOf(
    Triple(Vec3.X, X_AXIS, "X"),
    Triple(Vec3.Y, Y_AXIS, "Y"),
    Triple(Vec3.Z, Z_AXIS, "Z"),
)
private const val AXIS_LENGTH = 2.7
private const val LETTER_GAP = 0.35
private val AXIS = 2.dp

// Each axis is drawn in this many pieces, each faint where the cube hides its middle, and how faint that is.
private const val AXIS_STEPS = 27
private const val BEHIND = 0.3f

// Inside the cube is within this of its middle, so its seen edges are not hidden by it; a view this square to an axis
// looks along a face.
private const val INSIDE = 1 - 1e-6
private const val ALONG_FACE = 1e-12
private const val LIT = 0.55f
private const val HALF = 0.5f

// How much of a face its label may take, across and down.
private const val TEXT_WIDTH = 0.62f
private const val TEXT_HEIGHT = 0.3f
private const val LEGIBILITY = 1.6f
private const val FACING = 1e-6
private const val EDGE_ON = 1e-3f

// A view looks from a part of the cube already when it looks along it to within this.
private const val ALREADY = 1e-9

// The arrows' arc, as a share of half the drawing, just round the cube; the angle between the arrows, in degrees from
// the right, how far each starts from it and how far round it runs; how near the arc, as a share of half the drawing,
// and how many degrees past its ends, the pointer is on an arrow; how it is drawn.
private const val SPIN_RADIUS = 0.78f
private const val SPIN_MIDDLE = 45f
private const val SPIN_GAP = 7f
private const val SPIN_SWEEP = 28f
private const val SPIN_REACH = 0.1f
private const val SPIN_SLACK = 4f
private const val SPIN_STEPS = 12
private const val SPIN_ALPHA = 0.55f
private const val HEAD_WIDTH = 0.6f
private const val DEGREES = 180 / PI
private val SPIN_STROKE = 2.dp
private val SPIN_HEAD = 7.dp
