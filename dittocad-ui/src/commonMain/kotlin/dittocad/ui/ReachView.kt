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

/** Marks what the viewport says while a handle waits for the model to be clicked. */
const val REACH_HINT = "reach-hint"

/**
 * What the viewport shows while [reaching] waits for a click: what to do, at the top; a dashed line from the handle to
 * where the pointer would bring it, a ring there, filled on a corner; and the size that would make, or that it cannot.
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
    toward?.let { reach ->
        val above = with(LocalDensity.current) { ABOVE.toPx() }
        Centred(reach.pixel - Offset(0f, above)) {
            val text = if (reach.reachable) Notation.ON_MODEL.length(reach.length) else "cannot reach: a size is never zero or less"
            Text(text, style = MaterialTheme.typography.labelLarge.copy(shadow = halo(colors.background)), color = colour)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainerHigh,
            shadowElevation = 4.dp,
            modifier = Modifier.padding(top = 12.dp).testTag(REACH_HINT),
        ) {
            Text(
                "Click a vertex, an edge or a face to bring the ${reaching.handle.name.lowercase()} there · Escape cancels",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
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
private val ABOVE = 20.dp
