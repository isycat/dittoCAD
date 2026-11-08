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
 * to turn to. The part of the cube under the pointer lights, on every face it spans, and a click [turns] to it.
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
    }
}

/** A face of the cube: its outward [normal], and the directions its label reads [right] and [up] along. */
private class CubeFace(val normal: CubeView, val right: CubeView, val up: CubeView, val label: String) {
    /** The view the cell in [column] and [row] stands for, counting from the label's top left: a corner, an edge or the face. */
    fun viewOf(column: Int, row: Int): CubeView = normal + right * (column - 1) + up * (1 - row)

    fun legibility(camera: Camera): Float = (normal.direction dot camera.facing).toFloat().times(LEGIBILITY).coerceIn(0f, 1f)

    fun onScreen(camera: Camera, size: Size): Quad {
        val centre = Offset(size.width / 2, size.height / 2)
        val scale = size.minDimension / 2 / sqrt(3f) * FILL
        fun point(p: Vec3) = camera.onScreen(p).let { centre + Offset(it.x.toFloat(), -it.y.toFloat()) * scale }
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

private val CUBE_SIZE = 104.dp
private val EDGE = 1.dp
private const val FILL = 0.96f
private const val LIT = 0.55f
private const val HALF = 0.5f

// How much of a face its label may take, across and down.
private const val TEXT_WIDTH = 0.62f
private const val TEXT_HEIGHT = 0.3f
private const val LEGIBILITY = 1.6f
private const val FACING = 1e-6
private const val EDGE_ON = 1e-3f
