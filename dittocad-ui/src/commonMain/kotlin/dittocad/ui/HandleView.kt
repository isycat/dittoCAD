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
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** Marks each drag handle on the model, by what it moves. */
const val DRAG_HANDLE = "drag-handle"

/** What the handles of one feature do: [set] what a drag changes; [pick] a handle to bring to what is clicked next. */
class HandleActions(val set: (List<Change>) -> Unit, val pick: (Handle) -> Unit)

/**
 * The [handles] on the model, as arrows pointing the way their faces move out; the move handle at an origin as
 * moonshine's is, an arrow along each of X, Y and Z from the origin in the axis's colour, the same length on the screen
 * however near or far, shortened only as an axis turns towards the viewer. Pressing one shows its size beside it at
 * once. Moving the pointer past a few pixels drags it along its arrow, setting the size as the pointer goes: one edit
 * of [session] that undoes at once. The size snaps to round steps for the zoom, to steps ten times larger while Ctrl
 * is held, and not at all while Shift is. A press let go without moving past the dead zone is a click: it picks the
 * handle, so the next click on the model brings its face there.
 */
@Composable
fun DragHandles(
    session: Session,
    handles: List<Handle>,
    camera: Camera,
    width: Int,
    height: Int,
    actions: HandleActions,
    near: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val arrow = with(LocalDensity.current) { ARROW.toPx() }
    val gizmo = with(LocalDensity.current) { GIZMO_LENGTH.toPx() }
    val placed = handles.mapNotNull { handle -> onScreen(handle, camera, width, height)?.let { handle to it } }
    // A move handle's arrow, from the origin to its head's tip, where it is drawn at all.
    val gizmoArrows = placed.filter { it.first.gizmoAxis != null }.associate { (handle, screen) ->
        val tip = gizmoReach(handle, camera, width, height, gizmo)?.let { reach ->
            camera.project(handle.at + handle.direction * reach, width, height)?.pixel
        }
        handle.name to tip?.let { screen.at to Offset(it.x.toFloat(), it.y.toFloat()) }
    }
    val waiting = session.view.reaching?.handle?.name
    Canvas(Modifier.fillMaxSize()) {
        placed.forEach { (handle, screen) ->
            val axis = handle.gizmoAxis
            if (axis == null) {
                // Near the pointer only: full close by, fading out over a zone, and gone further off, unless held.
                val fade = if (near && session.view.dragging == null) nearness(session.view.pointer, screen, arrow) else 1f
                if (fade <= 0f) return@forEach
                val colour = (if (handle.name == waiting) colors.tertiary else colors.primary).let { it.copy(alpha = it.alpha * fade) }
                drawHandle(screen, arrow, colour, footOf(handle, camera, width, height, FOOT_SQUARE.toPx()))
            } else {
                // The move handle shows whole wherever the pointer is, as moonshine's gizmo does.
                gizmoArrows[handle.name]?.let { (from, to) ->
                    val colour = if (handle.name == waiting) colors.tertiary else GIZMO_COLOURS[axis]
                    val facing = kotlin.math.abs(handle.direction dot camera.facing).toFloat()
                    drawGizmoArrow(from, to, if (facing > END_ON_FACING) colour.copy(alpha = END_ON_ALPHA) else colour)
                }
            }
        }
        // The origin the move handle stands on.
        placed.firstOrNull { it.first.gizmoAxis != null }?.let { (_, screen) -> drawCircle(colors.onSurface, PIVOT.toPx(), screen.at) }
    }
    placed.forEach { (handle, screen) ->
        val centre = if (handle.gizmoAxis == null) {
            screen.at + screen.along * (arrow / 2)
        } else {
            // On the arrow towards its head, where it is long enough to hold the grip clear of the origin.
            gizmoArrows[handle.name]?.let { (from, to) -> from + (to - from) * GIZMO_GRIP_AT }
                ?.takeIf { (it - screen.at).getDistance() >= gizmo * GIZMO_SHORTEST }
        }
        centre?.let { Grip(session, handle, screen, actions, it) }
    }
}

/**
 * How far along [handle], in millimetres, [pixels] on the screen reach at its foot as [camera] shows it in a [width] by
 * [height] image, as if the handle were seen square on: so its arrow is the same length on the screen however near.
 */
fun gizmoReach(handle: Handle, camera: Camera, width: Int, height: Int, pixels: Float): Double? {
    val foot = camera.project(handle.at, width, height)?.pixel ?: return null
    val aside = camera.project(handle.at + camera.right, width, height)?.pixel ?: return null
    val perMillimetre = (aside - foot).length.takeIf { it > 0.0 } ?: return null
    return pixels / perMillimetre
}

/** How much a handle at [screen], its arrow [arrow] pixels long, shows with the pointer at [pointer]: 1 close by, 0 far off. */
private fun DrawScope.nearness(pointer: Offset?, screen: ScreenHandle, arrow: Float): Float {
    val at = pointer ?: return 0f
    val tip = screen.at + screen.along * arrow
    val along = ((at - screen.at).x * screen.along.x + (at - screen.at).y * screen.along.y).coerceIn(0f, arrow)
    val distance = (at - (screen.at + screen.along * along)).getDistance()
    val (full, gone) = NEAR_FULL.toPx() to NEAR_GONE.toPx()
    val t = ((gone - distance) / (gone - full)).coerceIn(0f, 1f)
    return if (tip == at) 1f else t * t * (1 + 2 * (1 - t))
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
private fun Grip(session: Session, handle: Handle, screen: ScreenHandle, actions: HandleActions, middle: Offset) {
    val density = LocalDensity.current
    val (grip, deadZone) = with(density) { GRIP.toPx() to DEAD_ZONE.toPx() }
    val place = IntOffset((middle.x - grip / 2).roundToInt(), (middle.y - grip / 2).roundToInt())
    // Where the grip stays while it is held, so the pointer is measured against something that does not move.
    var held by remember { mutableStateOf<IntOffset?>(null) }
    // The gesture below lives as long as the handle does: it reads each of these as it is now, never as it first was.
    val current by rememberUpdatedState(handle)
    val shown by rememberUpdatedState(screen)
    val placed by rememberUpdatedState(place)
    val doing by rememberUpdatedState(actions)
    val pointer = remember { MutableInteractionSource() }
    val pointed by pointer.collectIsHoveredAsState()
    val gesture = Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(handle.name) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            // Measured along the arrow as it was pressed, from the size it had then; the grip stays put meanwhile.
            val along = shown
            val pressed = current
            val start = pressed.length
            held = placed
            session.view.dragging = LiveDrag(pressed, start, Snap.ZOOM)
            var moving = false
            var last: List<Change>? = null
            var pressing = true
            while (pressing) {
                val event = awaitPointerEvent()
                // The release is the handle's too: nothing under it takes the click as its own.
                event.changes.firstOrNull { it.id == down.id && !it.pressed }?.consume()
                val change = event.changes.firstOrNull { it.id == down.id }?.takeIf { it.pressed }
                pressing = change != null
                val travel = change?.let { it.position - down.position } ?: Offset.Zero
                if (change != null && !moving && travel.getDistance() > deadZone) {
                    moving = true
                    session.beginGesture()
                }
                if (change != null && moving) {
                    change.consume()
                    val snap = snapOf(event)
                    val step = stepFor(1.0 / along.pixelsPerMillimetre, snap)
                    // The change snaps, not the size: back where it was pressed, the size is exactly what it was.
                    val delta =
                        stepped(((travel.x * along.along.x + travel.y * along.along.y) / along.pixelsPerMillimetre).toDouble(), step)
                    // A size never goes below one step; a position goes where it is dragged.
                    val length = (start + delta).let { if (pressed.free) it else it.coerceAtLeast(step) }
                    session.view.dragging = LiveDrag(pressed, length, snap)
                    val next = if (length == start) null else pressed.drag(length)
                    if (next != last) {
                        last = next
                        if (next == null) session.backToGestureStart() else doing.set(next)
                    }
                }
            }
            session.view.dragging = null
            held = null
            // A click picks the handle for a target; a press held still and let go is no click, and changes nothing.
            val quick =
                (currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis) - down.uptimeMillis <=
                    viewConfiguration.longPressTimeoutMillis
            if (moving) {
                session.endGesture()
            } else if (quick) {
                doing.pick(current)
            }
        }
    }
    Box(Modifier.offset { held ?: place }.size(GRIP).testTag("$DRAG_HANDLE:${handle.name}").hoverable(pointer).then(gesture)) {
        if (pointed && held == null) {
            Canvas(Modifier.fillMaxSize()) { drawCircle(Color.White.copy(alpha = GLOW), size.minDimension / 2) }
        }
    }
}

/** How the keys held while dragging snap the size. */
@OptIn(ExperimentalComposeUiApi::class)
private fun snapOf(event: PointerEvent): Snap = when {
    event.keyboardModifiers.isShiftPressed -> Snap.NONE
    event.keyboardModifiers.isCtrlPressed -> Snap.LARGE
    else -> Snap.ZOOM
}

/**
 * The square at [handle]'s foot, lying on its face, about [pixels] across as [camera] shows it in a [width] by
 * [height] image: its corners on the screen, or null where they are not all in front of the eye.
 */
private fun footOf(handle: Handle, camera: Camera, width: Int, height: Int, pixels: Float): List<Offset>? {
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val foot = pixel(handle.at) ?: return null
    val perMillimetre = pixel(handle.at + camera.right)?.let { (it - foot).getDistance() }?.takeIf { it > 0f } ?: return null
    val half = pixels / 2 / perMillimetre
    // On the face, square to its own edges: along its longest straight edge, or else the model's axis that lies
    // flattest on it, never turned to the screen.
    val normal = handle.direction.normalized()
    val along = handle.lying ?: listOf(Vec3.X, Vec3.Y, Vec3.Z).minBy { kotlin.math.abs(it dot normal) }
    val u = (along - normal * (along dot normal)).normalized()
    val v = normal cross u
    val corners = listOf(u + v, u - v, -u - v, -u + v).map { pixel(handle.at + it * half.toDouble()) }
    return corners.takeIf { list -> list.all { it != null } }?.map { it!! }
}

/** An arrow from [screen]'s foot along its direction, [length] pixels long, with the square [foot] at its foot. */
private fun DrawScope.drawHandle(screen: ScreenHandle, length: Float, colour: Color, foot: List<Offset>?) {
    val tip = screen.at + screen.along * length
    val square = Offset(-screen.along.y, screen.along.x)
    val head = HEAD.toPx()
    val base = tip - screen.along * head
    if (foot != null) {
        val outline = Path().apply {
            moveTo(foot[0].x, foot[0].y)
            foot.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        drawPath(outline, colour.copy(alpha = FOOT_FILL))
        drawPath(outline, colour, style = Stroke(SHAFT.toPx() / 2))
    } else {
        drawCircle(colour, FOOT.toPx(), screen.at)
    }
    drawLine(colour, screen.at, base, SHAFT.toPx())
    val arrowhead = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + square.x * head / 2, base.y + square.y * head / 2)
        lineTo(base.x - square.x * head / 2, base.y - square.y * head / 2)
        close()
    }
    drawPath(arrowhead, colour)
}

/**
 * An arrow of the move handle, as moonshine draws its gizmo's: from [from], the origin, to its head's tip at [to], its
 * shaft starting a little way out so the three arrows do not crowd the origin, its head the last fifth.
 */
private fun DrawScope.drawGizmoArrow(from: Offset, to: Offset, colour: Color) {
    val along = to - from
    val length = along.getDistance()
    if (length < GIZMO_SHORTEST_PIXELS.toPx()) return
    val unit = along / length
    val square = Offset(-unit.y, unit.x) * GIZMO_HEAD_HALF_WIDTH.toPx()
    val base = from + along * GIZMO_HEAD_FROM
    drawLine(colour, from + along * GIZMO_SHAFT_FROM, base, GIZMO_SHAFT.toPx())
    val head = Path().apply {
        moveTo(to.x, to.y)
        lineTo(base.x + square.x, base.y + square.y)
        lineTo(base.x - square.x, base.y - square.y)
        close()
    }
    drawPath(head, colour)
}

/** The length of the move handle's arrows on the screen, as moonshine's gizmo has them. */
val GIZMO_LENGTH = 110.dp

/** How far out, as a share of an arrow's length, a coordinate being typed stands: past its head. */
const val GIZMO_LABEL_AT = 1.25f

// The arrows in the model's axes' colours, as the view cube draws them; faded where one points at the viewer within
// this cosine, as moonshine fades its own.
private val GIZMO_COLOURS = listOf(X_AXIS, Y_AXIS, Z_AXIS)
private const val END_ON_FACING = 0.97f
private const val END_ON_ALPHA = 0.25f

// Each arrow's shaft from this share of its length to its head, which starts at that share; how wide and thick.
private const val GIZMO_SHAFT_FROM = 0.15f
private const val GIZMO_HEAD_FROM = 0.8f
private val GIZMO_HEAD_HALF_WIDTH = 6.dp
private val GIZMO_SHAFT = 3.dp

// Where on an arrow its grip is, as a share of its length; an arrow shorter than a share of its full length, or than
// so many pixels, is seen too nearly end on to hold or draw.
private const val GIZMO_GRIP_AT = 0.62f
private const val GIZMO_SHORTEST = 0.3f
private val GIZMO_SHORTEST_PIXELS = 6.dp
private val PIVOT = 3.dp

// Near the pointer only, a handle shows fully within the first distance of it and fades out by the second.
private val NEAR_FULL = 56.dp
private val NEAR_GONE = 150.dp

// How far a handle reaches from its foot: its arrow, with room for the grip at its end.
val HANDLE_REACH = 44.dp
private val ARROW = 34.dp
private val GRIP = 30.dp
private val FOOT = 4.dp

// The square at a handle's foot: about this wide on the screen, filled this strongly.
private val FOOT_SQUARE = 12.dp
private const val FOOT_FILL = 0.35f
private val SHAFT = 2.5.dp
private val HEAD = 11.dp
private const val GLOW = 0.12f

// How far a press must move before it drags: a click that wobbles a little changes nothing.
private val DEAD_ZONE = 4.dp

// A handle whose millimetre is shorter than this many pixels on screen is seen end on, and cannot be dragged along.
private const val END_ON = 0.05f
