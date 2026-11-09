package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Marks the view cube. */
const val VIEW_CUBE = "view-cube"

/** A view a cube's face, edge or corner stands for: the direction it looks from, each axis -1, 0 or 1. */
data class CubeView(val x: Int, val y: Int, val z: Int) {
    operator fun plus(other: CubeView) = CubeView(x + other.x, y + other.y, z + other.z)

    operator fun times(scale: Int) = CubeView(x * scale, y * scale, z * scale)

    val direction: Vec3 get() = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
}

/**
 * The camera's orientation as a cube seen the way the model is: each face named, each face, edge and corner a view
 * to turn to, and the model's X, Y and Z axes from the cube's corner at the origin, in red, green and blue with their
 * letters; a line shows faintly where the cube hides it, and a letter the cube hides is hidden. The part of the cube
 * under the pointer lights, on every face it spans, and a click [turns] to it.
 */
@Composable
fun ViewCube(camera: Camera, turns: (CubeView) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    var hovered by remember { mutableStateOf<CubeView?>(null) }
    val seen by rememberUpdatedState(camera)
    val input = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val at = event.changes.first().position
                val view = viewAt(seen, at, size.width.toFloat(), size.height.toFloat())
                when (event.type) {
                    PointerEventType.Move, PointerEventType.Enter -> hovered = view
                    PointerEventType.Exit -> hovered = null
                    PointerEventType.Release -> view?.let(turns)
                }
            }
        }
    }
    Canvas(modifier.size(CUBE_SIZE).testTag(VIEW_CUBE).semantics { contentDescription = "view cube" }.then(input)) {
        // Each axis's letter where the cube is in front of it goes first, for the cube to cover.
        val letters = AXES.map { (direction, colour, letter) ->
            val tip = CORNER + direction * (AXIS_LENGTH + LETTER_GAP)
            val layout = measurer.measure(letter, style.copy(color = colour, shadow = halo(colors.surface)))
            Triple(
                hidden(tip, camera.facing),
                layout,
                cubePoint(camera, size, tip) - Offset(layout.size.width / 2f, layout.size.height / 2f),
            )
        }
        letters.filter { it.first }.forEach { (_, layout, at) -> drawText(layout, topLeft = at) }
        visibleFaces(camera).forEach { face ->
            val quad = face.onScreen(camera, size)
            CELLS.forEach { (column, row) ->
                val cell = quad.cell(column, row)
                val lit = face.viewOf(column, row) == hovered
                drawPath(cell, if (lit) colors.primary.copy(alpha = LIT) else colors.surfaceContainerHighest)
            }
            drawPath(quad.outline(), colors.outline, style = Stroke(EDGE.toPx()))
            val layout = measurer.measure(face.label, style.copy(color = colors.onSurfaceVariant.copy(alpha = face.legibility(camera))))
            withTransform({ transform(quad.labelMatrix(layout.size.width.toFloat(), layout.size.height.toFloat())) }) {
                drawText(layout)
            }
        }
        // Over the cube, fainter where the cube is in front of it, so every axis shows from any side.
        AXES.forEach { (direction, colour, _) ->
            for (step in 0 until AXIS_STEPS) {
                val (from, to) = step * AXIS_LENGTH / AXIS_STEPS to (step + 1) * AXIS_LENGTH / AXIS_STEPS
                val faint = hidden(CORNER + direction * ((from + to) / 2), camera.facing)
                val ends = listOf(from, to).map { cubePoint(camera, size, CORNER + direction * it) }
                drawLine(colour.copy(alpha = if (faint) BEHIND else 1f), ends[0], ends[1], AXIS.toPx())
            }
        }
        letters.filterNot { it.first }.forEach { (_, layout, at) -> drawText(layout, topLeft = at) }
    }
}

/** Whether the cube hides [p], in the cube's own units, from a view from [facing]: the way to the viewer runs through it. */
private fun hidden(p: Vec3, facing: Vec3): Boolean {
    var near = 0.0
    var far = Double.POSITIVE_INFINITY
    for ((at, along) in listOf(p.x to facing.x, p.y to facing.y, p.z to facing.z)) {
        if (abs(along) < ALONG_FACE) {
            if (abs(at) >= INSIDE) return false
        } else {
            val (a, b) = (-INSIDE - at) / along to (INSIDE - at) / along
            near = max(near, minOf(a, b))
            far = minOf(far, max(a, b))
        }
    }
    return near < far
}

/** A face of the cube: its outward [normal], and the directions its label reads [right] and [up] along. */
private class CubeFace(val normal: CubeView, val right: CubeView, val up: CubeView, val label: String) {
    /** The view the cell in [column] and [row] stands for, counting from the label's top left: a corner, an edge or the face. */
    fun viewOf(column: Int, row: Int): CubeView = normal + right * (column - 1) + up * (1 - row)

    fun legibility(camera: Camera): Float = (normal.direction dot camera.facing).toFloat().times(LEGIBILITY).coerceIn(0f, 1f)

    fun onScreen(camera: Camera, size: Size): Quad {
        fun point(p: Vec3) = cubePoint(camera, size, p)
        val origin = point(normal.direction - right.direction + up.direction)
        return Quad(
            origin,
            point(normal.direction + right.direction + up.direction) - origin,
            point(normal.direction - right.direction - up.direction) - origin,
        )
    }
}

/** A face as drawn: its label's top-left corner, and the screen vectors along its label's width and down its height. */
private class Quad(val origin: Offset, val across: Offset, val down: Offset) {
    fun at(u: Float, v: Float): Offset = origin + across * u + down * v

    fun outline(): Path = polygon(listOf(at(0f, 0f), at(1f, 0f), at(1f, 1f), at(0f, 1f)))

    fun cell(column: Int, row: Int): Path {
        val (u0, u1) = BANDS[column]
        val (v0, v1) = BANDS[row]
        return polygon(listOf(at(u0, v0), at(u1, v0), at(u1, v1), at(u0, v1)))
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

/** Where [p], in the cube's own units (the cube from -1 to 1), is drawn in an image of [size] as [camera] turns it. */
private fun cubePoint(camera: Camera, size: Size, p: Vec3): Offset {
    val centre = Offset(size.width / 2, size.height / 2)
    val scale = size.minDimension / 2 / sqrt(3f) * CUBE_FILL
    return camera.onScreen(p).let { centre + Offset(it.x.toFloat(), -it.y.toFloat()) * scale }
}

private fun polygon(corners: List<Offset>) = Path().apply {
    moveTo(corners.first().x, corners.first().y)
    corners.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}

private fun visibleFaces(camera: Camera): List<CubeFace> = FACES.filter { (it.normal.direction dot camera.facing) > FACING }

/** The view under [at] on a cube drawn [width] by [height] pixels, or null where no face is. */
internal fun viewAt(camera: Camera, at: Offset, width: Float, height: Float): CubeView? =
    visibleFaces(camera).firstNotNullOfOrNull { face ->
        face.onScreen(camera, Size(width, height)).fractionsAt(at)?.let { (u, v) -> face.viewOf(band(u), band(v)) }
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

private val CUBE_SIZE = 120.dp
private val EDGE = 1.dp

// How much of the image the cube spans, leaving room around it for the axes and their letters.
internal const val CUBE_FILL = 0.7f

// The axes: from the cube's corner at the origin, each its direction, colour and letter, and how far they run.
private val CORNER = Vec3(-1.0, -1.0, -1.0)
private val AXES = listOf(
    Triple(Vec3.X, Color(0xFFE5534B), "X"),
    Triple(Vec3.Y, Color(0xFF57AB5A), "Y"),
    Triple(Vec3.Z, Color(0xFF539BF5), "Z"),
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
