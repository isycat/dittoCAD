package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import kotlin.math.roundToInt

/** What a press held still on the model reaches: every face under it, nearest first, listed at [at] on the screen. */
class Through(val at: Offset, val faces: List<FaceKey>)

/**
 * The faces under a press held still, listed where it was held, nearest first. Pointing at one lights it over whatever
 * is in front of it; a click picks it; Escape or a click elsewhere closes the list.
 */
@Composable
fun ThroughList(session: Session, through: Through) {
    fun close() {
        session.view.through = null
        session.view.pointing = null
    }
    Box(Modifier.offset { IntOffset(through.at.x.roundToInt(), through.at.y.roundToInt()) }) {
        DropdownMenu(expanded = true, onDismissRequest = ::close) {
            through.faces.forEachIndexed { index, face ->
                val stands = Selection.Faces(listOf(face))
                DropdownMenuItem(
                    text = { Text(describe(session, stands).orEmpty(), style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        session.view.select(face)
                        close()
                    },
                    modifier = Modifier.testTag("$THROUGH:$index").pointerInput(face) {
                        awaitPointerEventScope {
                            while (true) {
                                when (awaitPointerEvent().type) {
                                    PointerEventType.Enter -> session.view.pointing = stands
                                    PointerEventType.Exit -> if (session.view.pointing == stands) session.view.pointing = null
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/**
 * The face pointed at in the list of faces under a held press, drawn over everything in front of it as [camera] shows
 * it in a [width] by [height] image: filled in the accent where it faces the viewer, striped where it faces away.
 */
@Composable
fun ThroughHighlight(session: Session, camera: Camera, width: Int, height: Int) {
    if (session.view.through == null) return
    val face = (session.view.pointing as? Selection.Faces)?.faces?.singleOrNull() ?: return
    val mesh = session.view.shown.bodies.firstOrNull { it.id == face.body }?.mesh?.faces?.firstOrNull { it.face == face.face } ?: return
    val colour = MaterialTheme.colorScheme.primary
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val path = Path()
    for (t in mesh.triangles.indices step CORNERS) {
        val corners = (0 until CORNERS).mapNotNull { pixel(mesh.positions[mesh.triangles[t + it]]) }
        if (corners.size == CORNERS) {
            path.moveTo(corners[0].x, corners[0].y)
            corners.drop(1).forEach { path.lineTo(it.x, it.y) }
            path.close()
        }
    }
    // Facing away where its normals, on the whole, point away from the viewer.
    val away = (mesh.normals.fold(Vec3.ZERO) { sum, normal -> sum + normal } dot camera.facing) < 0
    Canvas(Modifier.fillMaxSize()) {
        if (away) {
            drawPath(path, colour.copy(alpha = BEHIND_FILL))
            clipPath(path) {
                val gap = STRIPE_GAP.toPx()
                var x = -size.height
                while (x < size.width) {
                    drawLine(colour.copy(alpha = STRIPE), Offset(x, 0f), Offset(x + size.height, size.height), STRIPE_WIDTH.toPx())
                    x += gap
                }
            }
        } else {
            drawPath(path, colour.copy(alpha = FILL))
        }
    }
}

/** Marks each entry of the list of faces under a held press, by its place in the list, nearest first. */
const val THROUGH = "through"

private const val CORNERS = 3
private const val FILL = 0.45f
private const val BEHIND_FILL = 0.12f
private const val STRIPE = 0.6f
private val STRIPE_GAP = 7.dp
private val STRIPE_WIDTH = 2.dp
