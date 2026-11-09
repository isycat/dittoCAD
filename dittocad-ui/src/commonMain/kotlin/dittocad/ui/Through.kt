package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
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
                MenuRow(
                    describe(session, stands).orEmpty(),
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
 * it: filled in the accent where it faces the viewer, striped where it faces away.
 */
@Composable
fun ThroughHighlight(session: Session, camera: Camera) {
    if (session.view.through == null) return
    val face = (session.view.pointing as? Selection.Faces)?.faces?.singleOrNull() ?: return
    val colour = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) { drawOver(session, listOf(face), camera, colour, Strength(FILL, BEHIND_FILL, STRIPE)) }
}

/**
 * What is selected, drawn faintly over whatever is in front of it, as [camera] shows it in a [width] by [height]
 * image: filled where it faces the viewer, striped where it faces away; where the view menu shows the selection
 * through, which it does at first.
 */
@Composable
fun SelectionThrough(session: Session, camera: Camera, width: Int, height: Int) {
    if (!session.view.selectionThrough) return
    val faces = highlightedFaces(session, session.view.selection)
    if (faces.isEmpty() || width <= 0 || height <= 0) return
    val colour = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) { drawOver(session, faces, camera, colour, Strength(SELECTED_FILL, SELECTED_BEHIND, SELECTED_STRIPE)) }
}

/** How strongly faces are drawn over everything: the [fill] of one facing the viewer; of one facing away, [behind] and its [stripe]. */
private class Strength(val fill: Float, val behind: Float, val stripe: Float)

/** [faces] over everything, as [camera] shows them in this drawing: filled where they face the viewer, else striped. */
private fun DrawScope.drawOver(session: Session, faces: List<FaceKey>, camera: Camera, colour: Color, strength: Strength) {
    val (width, height) = size.width.roundToInt().coerceAtLeast(1) to size.height.roundToInt().coerceAtLeast(1)
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    faces.forEach { face ->
        val mesh =
            session.view.shown.bodies.firstOrNull { it.id == face.body }?.mesh?.faces?.firstOrNull { it.face == face.face }
                ?: return@forEach
        val path = Path()
        for (t in mesh.triangles.indices step CORNERS) {
            (0 until CORNERS).mapNotNull {
                pixel(mesh.positions[mesh.triangles[t + it]])
            }.takeIf { it.size == CORNERS }?.let(path::triangle)
        }
        // Facing away where its normals, on the whole, point away from the viewer.
        val away = (mesh.normals.fold(Vec3.ZERO) { sum, normal -> sum + normal } dot camera.facing) < 0
        if (away) {
            drawPath(path, colour.copy(alpha = strength.behind))
            clipPath(path) { stripes(colour.copy(alpha = strength.stripe)) }
        } else {
            drawPath(path, colour.copy(alpha = strength.fill))
        }
    }
}

/** Adds the triangle between [corners] to the path. */
private fun Path.triangle(corners: List<Offset>) {
    moveTo(corners[0].x, corners[0].y)
    corners.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}

/** Slanted stripes in [colour] across the whole drawing. */
private fun DrawScope.stripes(colour: Color) {
    val gap = STRIPE_GAP.toPx()
    var x = -size.height
    while (x < size.width) {
        drawLine(colour, Offset(x, 0f), Offset(x + size.height, size.height), STRIPE_WIDTH.toPx())
        x += gap
    }
}

/** Marks each entry of the list of faces under a held press, by its place in the list, nearest first. */
const val THROUGH = "through"

private const val CORNERS = 3
private const val FILL = 0.45f
private const val BEHIND_FILL = 0.12f
private const val STRIPE = 0.6f

// The selection through what is in front of it: fainter than a face pointed at in the list.
private const val SELECTED_FILL = 0.14f
private const val SELECTED_BEHIND = 0.06f
private const val SELECTED_STRIPE = 0.3f
private val STRIPE_GAP = 7.dp
private val STRIPE_WIDTH = 2.dp
