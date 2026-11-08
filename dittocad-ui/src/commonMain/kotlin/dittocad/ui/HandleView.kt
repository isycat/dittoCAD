package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.roundToInt

/** Marks each drag handle on the model, by the size it drags. */
const val DRAG_HANDLE = "drag-handle"

/**
 * The [handles] on the model, as arrows pointing the way their sizes grow. Dragging one along its arrow sets its size
 * as the pointer goes, snapped to round steps for the zoom, through [set], as one edit of [session] that undoes at
 * once; the size's label on the model shows it as it changes. A handle whose size a formula gives is drawn faint, and
 * its tooltip says why it does not drag.
 */
@Composable
fun DragHandles(session: Session, handles: List<Handle>, camera: Camera, width: Int, height: Int, set: (Drag) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val arrow = with(density) { ARROW.toPx() }
    val placed = handles.mapNotNull { handle -> onScreen(handle, camera, width, height)?.let { handle to it } }
    Canvas(Modifier.fillMaxSize()) {
        placed.forEach { (handle, screen) ->
            drawHandle(screen, arrow, if (handle.drag == null) colors.outline else colors.primary)
        }
    }
    placed.forEach { (handle, screen) ->
        val grip = with(density) { GRIP.toPx() }
        val middle = screen.at + screen.along * (arrow / 2)
        val place = IntOffset((middle.x - grip / 2).roundToInt(), (middle.y - grip / 2).roundToInt())
        HoverTooltip(
            tooltip = { Tip(handle.why ?: "Drag to change the ${handle.field.label.lowercase()}") },
            modifier = Modifier.offset { place },
        ) {
            Grip(session, handle, screen, set, Modifier.size(GRIP).testTag("$DRAG_HANDLE:${handle.field.label}"))
        }
    }
}

/** Where a handle is on the screen: its foot, the unit direction its arrow points, and how many pixels a millimetre along it is. */
class ScreenHandle(val at: Offset, val along: Offset, val pixelsPerMillimetre: Float)

/** [handle] as [camera] shows it in a [width] by [height] image, or null where it is behind the eye or seen end on. */
fun onScreen(handle: Handle, camera: Camera, width: Int, height: Int): ScreenHandle? {
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val foot = pixel(handle.at) ?: return null
    val ahead = pixel(handle.at + handle.direction) ?: return null
    val step = ahead - foot
    val pixels = step.getDistance()
    return if (pixels < END_ON) null else ScreenHandle(foot, step / pixels, pixels)
}

@Composable
private fun Grip(session: Session, handle: Handle, screen: ScreenHandle, set: (Drag) -> Unit, modifier: Modifier) {
    val pointer = remember { MutableInteractionSource() }
    val pointed by pointer.collectIsHoveredAsState()
    val current by rememberUpdatedState(handle)
    val shown by rememberUpdatedState(screen)
    val drags = handle.drag != null
    val dragging = if (!drags) {
        Modifier
    } else {
        Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(handle.field) {
            // The drag is measured along the arrow as it was when the drag began, from the size it had then.
            var start = 0.0
            var travel = Offset.Zero
            var along = shown
            var last: Drag? = null
            detectDragGestures(
                onDragStart = {
                    start = current.length
                    travel = Offset.Zero
                    along = shown
                    session.beginGesture()
                },
                onDragEnd = { session.endGesture() },
                onDragCancel = { session.endGesture() },
            ) { change, amount ->
                change.consume()
                travel += amount
                val moved = (travel.x * along.along.x + travel.y * along.along.y) / along.pixelsPerMillimetre
                val length = snapped(start + moved, 1.0 / along.pixelsPerMillimetre)
                current.drag?.invoke(length)?.takeIf { it != last }?.let { step ->
                    last = step
                    set(step)
                }
            }
        }
    }
    Box(modifier.hoverable(pointer).then(dragging)) {
        if (pointed && drags) {
            Canvas(Modifier.fillMaxSize()) { drawCircle(Color.White.copy(alpha = GLOW), size.minDimension / 2) }
        }
    }
}

/** An arrow from [screen]'s foot along its direction, [length] pixels long, with a dot at its foot. */
private fun DrawScope.drawHandle(screen: ScreenHandle, length: Float, colour: Color) {
    val tip = screen.at + screen.along * length
    val square = Offset(-screen.along.y, screen.along.x)
    val head = HEAD.toPx()
    val base = tip - screen.along * head
    drawCircle(colour, FOOT.toPx(), screen.at)
    drawLine(colour, screen.at, base, SHAFT.toPx())
    val arrowhead = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + square.x * head / 2, base.y + square.y * head / 2)
        lineTo(base.x - square.x * head / 2, base.y - square.y * head / 2)
        close()
    }
    drawPath(arrowhead, colour)
}

// How far a handle reaches from its foot: its arrow, with room for the grip at its end.
val HANDLE_REACH = 44.dp
private val ARROW = 34.dp
private val GRIP = 30.dp
private val FOOT = 4.dp
private val SHAFT = 2.5.dp
private val HEAD = 11.dp
private const val GLOW = 0.12f

// A handle whose millimetre is shorter than this many pixels on screen is seen end on, and cannot be dragged along.
private const val END_ON = 0.05f
