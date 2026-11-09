package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.kernel.math.Vec3
import dittocad.numbers.Notation
import dittocad.viewport.Camera
import kotlin.math.roundToInt

/** Marks each drag handle on the model, by what it moves, and the size shown beside one while it is held. */
const val DRAG_HANDLE = "drag-handle"
const val HELD_SIZE = "held-size"

/** What the handles of one feature do: [set] what a drag changes; [pick] a handle to bring to what is clicked next. */
class HandleActions(val set: (List<Change>) -> Unit, val pick: (Handle) -> Unit)

/**
 * The [handles] on the model, as arrows pointing the way their faces move out. Pressing one shows its size beside it at
 * once. Moving the pointer past a few pixels drags it along its arrow, setting the size as the pointer goes: one edit
 * of [session] that undoes at once. The size snaps to round steps for the zoom, to steps ten times larger while Ctrl
 * is held, and not at all while Shift is. A press let go without moving past the dead zone is a click: it picks the
 * handle, so the next click on the model brings its face there. A handle that does not drag is drawn faint, and its
 * tooltip says why.
 */
@Composable
fun DragHandles(session: Session, handles: List<Handle>, camera: Camera, width: Int, height: Int, actions: HandleActions) {
    val colors = MaterialTheme.colorScheme
    val arrow = with(LocalDensity.current) { ARROW.toPx() }
    val placed = handles.mapNotNull { handle -> onScreen(handle, camera, width, height)?.let { handle to it } }
    val waiting = session.view.reaching?.handle?.name
    Canvas(Modifier.fillMaxSize()) {
        placed.forEach { (handle, screen) ->
            val colour = when {
                !handle.drags -> colors.outline
                handle.name == waiting -> colors.tertiary
                else -> colors.primary
            }
            drawHandle(screen, arrow, colour)
        }
    }
    placed.forEach { (handle, screen) -> Grip(session, handle, screen, actions) }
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

/** A handle being held: where its grip stays meanwhile, where its size shows, the size, and how it snaps. */
private class Holding(val grip: IntOffset, val label: Offset, val length: Double, val step: Double, val snap: Snap)

@Composable
private fun Grip(session: Session, handle: Handle, screen: ScreenHandle, actions: HandleActions) {
    val density = LocalDensity.current
    val (arrow, grip, deadZone) = with(density) { Triple(ARROW.toPx(), GRIP.toPx(), DEAD_ZONE.toPx()) }
    val beside = with(density) { BESIDE.toPx() }
    val middle = screen.at + screen.along * (arrow / 2)
    val place = IntOffset((middle.x - grip / 2).roundToInt(), (middle.y - grip / 2).roundToInt())
    var held by remember { mutableStateOf<Holding?>(null) }
    val current by rememberUpdatedState(handle)
    val shown by rememberUpdatedState(screen)
    val pointer = remember { MutableInteractionSource() }
    val pointed by pointer.collectIsHoveredAsState()
    val gesture = Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(handle.name) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            // Measured along the arrow as it was pressed, from the size it had then; the grip stays put meanwhile.
            val along = shown
            val start = current.length
            val label = along.at + along.along * (arrow + beside)
            val zoomStep = stepFor(1.0 / along.pixelsPerMillimetre)
            held = Holding(place, label, start, zoomStep, Snap.ZOOM)
            var moving = false
            var last: List<Change>? = null
            var pressed = true
            while (pressed) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }?.takeIf { it.pressed }
                pressed = change != null
                val travel = change?.let { it.position - down.position } ?: Offset.Zero
                if (change != null && !moving && travel.getDistance() > deadZone) {
                    moving = true
                    session.beginGesture()
                }
                if (change != null && moving) {
                    change.consume()
                    val snap = snapOf(event)
                    val step = stepFor(1.0 / along.pixelsPerMillimetre, snap)
                    val length = snapped(start + (travel.x * along.along.x + travel.y * along.along.y) / along.pixelsPerMillimetre, step)
                    held = Holding(place, label, length, step, snap)
                    current.drag(length)?.takeIf { it != last }?.let { next ->
                        last = next
                        actions.set(next)
                    }
                }
            }
            if (moving) {
                session.endGesture()
            } else if (current.drags) {
                actions.pick(current)
            }
            held = null
        }
    }
    val tip = handle.why ?: "Drag to move it, Ctrl for large steps, Shift for none; click, then click the model to bring it there"
    HoverTooltip(tooltip = { Tip(tip) }, modifier = Modifier.offset { held?.grip ?: place }) {
        Box(Modifier.size(GRIP).testTag("$DRAG_HANDLE:${handle.name}").hoverable(pointer).then(if (handle.drags) gesture else Modifier)) {
            if ((pointed || held != null) && handle.drags) {
                Canvas(Modifier.fillMaxSize()) { drawCircle(Color.White.copy(alpha = GLOW), size.minDimension / 2) }
            }
        }
    }
    held?.let { HeldSize(it) }
}

/** How the keys held while dragging snap the size. */
@OptIn(ExperimentalComposeUiApi::class)
private fun snapOf(event: PointerEvent): Snap = when {
    event.keyboardModifiers.isShiftPressed -> Snap.NONE
    event.keyboardModifiers.isCtrlPressed -> Snap.LARGE
    else -> Snap.ZOOM
}

/** The size a held handle sets, beside its arrow's tip, with how it snaps and the keys that change that. */
@Composable
private fun HeldSize(held: Holding) {
    val colors = MaterialTheme.colorScheme
    val shadow = halo(colors.background)
    Centred(held.label) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.testTag(HELD_SIZE)) {
            Text(
                Notation.ON_MODEL.length(held.length),
                style = MaterialTheme.typography.titleMedium.copy(shadow = shadow),
                color = colors.primary,
            )
            val how = when (held.snap) {
                Snap.ZOOM -> "steps of ${Notation.ON_MODEL.length(held.step)} · Ctrl large · Shift none"
                Snap.LARGE -> "large steps of ${Notation.ON_MODEL.length(held.step)}"
                Snap.NONE -> "no snapping"
            }
            Text(how, style = MaterialTheme.typography.labelSmall.copy(shadow = shadow), color = colors.onSurfaceVariant)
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

// How far a press must move before it drags: a click that wobbles a little changes nothing.
private val DEAD_ZONE = 4.dp

// How far beyond its arrow's tip a held handle's size is shown.
private val BESIDE = 26.dp

// A handle whose millimetre is shorter than this many pixels on screen is seen end on, and cannot be dragged along.
private const val END_ON = 0.05f
