package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.numbers.Notation
import dittocad.viewport.Camera

/**
 * What the model shows while [reaching] waits for a click: a dashed line from the handle to where the pointer would
 * bring it, and a mark there, a dot on a vertex, a diamond on an edge, a ring on a face, a square on a plane, named
 * beside it. While its planes are held, the planes through the origin, [planesHalf] out along their axes, each in the
 * colour of the axis square to it, the one aimed at the clearest. The size it would make is heads-up.
 */
@Composable
fun ReachOverlay(reaching: Reaching, camera: () -> Camera, width: Int, height: Int, planesHalf: Double) {
    val colors = MaterialTheme.colorScheme
    val colour = colors.tertiary
    val foot = onScreen(reaching.handle, camera(), width, height)?.at
    val toward = reaching.toward
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelMedium
    Canvas(Modifier.fillMaxSize()) {
        if (reaching.planes) {
            OriginPlane.entries.forEach { plane ->
                val corners = plane.corners(planesHalf).map { camera().project(it, width, height)?.pixel ?: return@forEach }
                    .map { Offset(it.x.toFloat(), it.y.toFloat()) }
                val aimed = toward?.plane == plane
                val outline = Path().apply {
                    moveTo(corners.first().x, corners.first().y)
                    corners.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
                drawPath(outline, plane.colour.copy(alpha = if (aimed) AIMED_FILL else PLANE_FILL))
                drawPath(outline, plane.colour.copy(alpha = if (aimed) 1f else PLANE_LINE), style = Stroke(LINE.toPx()))
            }
        }
        if (foot != null && toward != null) {
            drawLine(
                colour,
                foot,
                toward.pixel,
                LINE.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())),
            )
            val ring = RING.toPx()
            snapMark(toward.on, toward.pixel, colour)
            toward.plane?.let { plane ->
                val name = measurer.measure(plane.name, label.copy(color = plane.colour, shadow = halo(colors.background)))
                drawText(name, topLeft = toward.pixel + Offset(ring + NAME_GAP.toPx(), -ring - name.size.height))
            }
        }
    }
}

/**
 * Where a click would pick a place for the move tool, [aimed], marked as what it is on; once point to point has its
 * point to move, [from], a dashed line from it to there.
 */
@Composable
fun PlaceOverlay(aimed: Pair<Vec3, Snapped>, from: Vec3?, camera: () -> Camera, width: Int, height: Int) {
    val colour = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxSize()) {
        // The camera read as the overlay is drawn, so a view turning redraws it without composing it again.
        val seen = camera()
        fun pixel(point: Vec3) = seen.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val at = pixel(aimed.first) ?: return@Canvas
        from?.let(::pixel)?.let { start ->
            drawLine(colour, start, at, LINE.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())))
            drawCircle(colour, RING.toPx(), start)
        }
        snapMark(aimed.second, at, colour)
    }
}

/**
 * The mark of a place aimed at, at [pixel], in [colour]: a vertex is a dot, a straight edge's middle a triangle, a centre
 * a ring round a dot, an edge a diamond, a face a ring, a plane a square.
 */
internal fun DrawScope.snapMark(on: Snapped, pixel: Offset, colour: Color) {
    val ring = RING.toPx()
    val line = Stroke(LINE.toPx())
    when (on) {
        Snapped.VERTEX -> drawCircle(colour, ring, pixel)
        Snapped.MIDPOINT -> drawPath(triangle(pixel, ring * DIAMOND), colour)
        Snapped.CENTRE -> {
            drawCircle(colour, ring * DIAMOND, pixel, style = line)
            drawCircle(colour, ring / 2, pixel)
        }
        Snapped.EDGE -> drawPath(diamond(pixel, ring * DIAMOND), colour)
        Snapped.FACE -> drawCircle(colour, ring, pixel, style = line)
        Snapped.PLANE -> drawRect(colour, pixel - Offset(ring, ring), Size(2 * ring, 2 * ring), style = line)
    }
}

/** A triangle standing on its base, centred at [at], [half] from its middle to its top. */
private fun triangle(at: Offset, half: Float) = Path().apply {
    moveTo(at.x, at.y - half)
    lineTo(at.x + half, at.y + half)
    lineTo(at.x - half, at.y + half)
    close()
}

/** A diamond centred at [at], [half] from its middle to each point. */
private fun diamond(at: Offset, half: Float) = Path().apply {
    moveTo(at.x, at.y - half)
    lineTo(at.x + half, at.y)
    lineTo(at.x, at.y + half)
    lineTo(at.x - half, at.y)
    close()
}

private const val DIAMOND = 1.3f

// How clearly the planes show, filled and outlined, and the one aimed at; how far a plane's name stands off its mark.
private const val PLANE_FILL = 0.04f
private const val AIMED_FILL = 0.1f
private const val PLANE_LINE = 0.5f
private val NAME_GAP = 4.dp
private val LINE = 1.5.dp
private val DASH = 5.dp
private val RING = 5.dp
