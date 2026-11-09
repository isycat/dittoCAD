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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.numbers.Notation
import dittocad.viewport.Camera

/**
 * What the model shows while [reaching] waits for a click: a dashed line from the handle to where the pointer would
 * bring it, and a mark there, a dot on a vertex, a diamond on an edge, a ring on a face. The size it would make, and
 * what a click does, are heads-up.
 */
@Composable
fun ReachOverlay(reaching: Reaching, camera: Camera, width: Int, height: Int) {
    val colors = MaterialTheme.colorScheme
    val colour = colors.tertiary
    val foot = onScreen(reaching.handle, camera, width, height)?.at
    val toward = reaching.toward
    Canvas(Modifier.fillMaxSize()) {
        if (foot != null && toward != null) {
            drawLine(
                colour,
                foot,
                toward.pixel,
                LINE.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH.toPx(), DASH.toPx())),
            )
            val ring = RING.toPx()
            // A vertex is a dot, an edge a diamond, a face a ring.
            when (toward.on) {
                Snapped.VERTEX -> drawCircle(colour, ring, toward.pixel)
                Snapped.EDGE -> drawPath(diamond(toward.pixel, ring * DIAMOND), colour)
                Snapped.FACE -> drawCircle(colour, ring, toward.pixel, style = Stroke(LINE.toPx()))
            }
        }
    }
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
private val LINE = 1.5.dp
private val DASH = 5.dp
private val RING = 5.dp
