package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hexagon
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Ray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Marks each drag handle on the model where it shows, by what it moves, at the place a press takes it. */
const val DRAG_HANDLE = "drag-handle"

/**
 * What the handles of one feature do: [set] what a drag changes; [pick] handles to bring to what is clicked next, one
 * arrow, or the move handle's three together; [snap] finds the corner or edge of anything else under the pointer, for
 * the move handle's origin point to drop on; [snapped] hears where handles were let go snapped onto. [model] is offered
 * a click let go on a handle before the handle picks it, with where and when it was let go and whether Shift was held:
 * true where the model under the handle took it, as the second click of a double click, or a click in an edit context
 * on what its feature can take (report 345).
 */
class HandleActions(
    val set: (List<Change>) -> Unit,
    val pick: (List<Handle>) -> Unit,
    val snap: (Offset) -> SnapTarget? = { null },
    val snapped: (List<Handle>, SnapTarget) -> Unit = { _, _ -> },
    val model: (Offset, Long, Boolean) -> Boolean = { _, _, _ -> false },
)

/**
 * The [handles] on the model, in one layer over everything else in the view: the pointer finds a handle, anywhere on
 * it, before whatever is in front of or behind it, and lights it whole. Face handles are arrows pointing the way their
 * faces move out. The move handle at an origin is moonshine's: an arrow along each of X, Y and Z from the origin in
 * the axis's colour, a square in each plane of two of them and a point at the origin, the same size on the screen
 * however near or far, an arrow faded as it turns to the viewer and a square put away as it turns edge on. Pressing a handle shows its size
 * beside it at once. Moving the pointer past a few pixels drags it, an arrow along itself, a square across its plane,
 * setting the numbers as the pointer goes: one edit of [session] that undoes at once. The numbers snap to round steps
 * for the zoom, to steps ten times larger while Ctrl is held, and not at all while Shift is. A press on an arrow let go
 * without moving past the dead zone is a click: it picks the handle, so the next click on the model brings its face
 * there. With [near], the face handles show only near the pointer, fading in as it comes close; the move handle always
 * shows whole (report 305); and while one is held the others stay as they were.
 */
@Composable
fun DragHandles(
    session: Session,
    handles: List<Handle>,
    camera: () -> Camera,
    width: Int,
    height: Int,
    actions: HandleActions,
    grips: HandleGrips,
    near: Boolean = false,
) {
    SideEffect { PanelWork.seen("DragHandles") }
    val colors = Ditto.colors
    val density = LocalDensity.current
    val view = session.view
    val held = view.dragging
    val heldKey = held?.let(::keyOf)
    // Where the pointer was as the drag began: the handles not held show as they did then, whatever the drag passes.
    val pressedAt = remember(heldKey) { view.pointer }
    // Where they are drawn, worked out where they are drawn, laid out and pointed at, and again only for another view:
    // turning the view composes none of this.
    val projected = remember(handles, width, height, density) {
        ByCamera { seen -> with(density) { drawnHandles(handles, Seen(seen, width, height)) } }
    }
    val drawnNow = { projected.of(camera()) }
    val nearness = with(density) { Nearness(NEAR_FULL.toPx(), NEAR_GONE.toPx()) }
    val waiting = view.reaching?.handle?.key
    val lock = rememberVectorPainter(Icons.Outlined.Lock)
    val regular = rememberVectorPainter(Icons.Outlined.Hexagon)
    Canvas(Modifier.fillMaxSize()) {
        val drawn = drawnNow()
        val pointer = if (held != null) pressedAt else view.pointer
        val lit = heldKey ?: HandleName.DISTANCE.takeIf { view.startingHold != null } ?: view.overHandle
        // The move handle shows whatever the view menu says of the others (report 305).
        val gizmo = drawn.filter { it.grab !is Grab.Along || it.grab.handle.gizmoAxis != null }
        val shown = drawn.mapNotNull { handle ->
            val fade = when {
                handle.key == lit -> 1f
                handle in gizmo -> handle.shown
                !near -> 1f
                else -> nearness.of(pointer, handle)
            }
            handle.takeIf { fade > 0f }?.let { it to fade }
        }
        // As things in the model are: the farther from the eye drawn first, so the nearer covers it, from any side.
        val eye = camera().eye
        // The move handle is drawn by the model view, in the model ([gizmoOf]); here only the rest of the handles.
        shown.filterNot { (handle, _) ->
            inGizmo(handle)
        }.sortedByDescending { (handle, _) -> depthOf(handle, eye) }.forEach { (handle, fade) ->
            val base = when (val grab = handle.grab) {
                is Grab.Across -> GIZMO_COLOURS[grab.normal]
                is Grab.Ring -> GIZMO_COLOURS.getOrElse(checkNotNull(grab.handle.gizmoAxis)) { colors.tertiary }
                is Grab.Centre -> colors.onSurface
                is Grab.Along -> when {
                    grab.handle.key == waiting -> colors.tertiary
                    handle.isMiddle -> colors.onSurface
                    // An arrow along a plane's own normal, whichever way it faces, in the accent the plane is drawn in.
                    grab.handle.gizmoAxis != null -> GIZMO_COLOURS.getOrElse(grab.handle.gizmoAxis) { colors.primary }
                    else -> colors.primary
                }
            }
            val colour = if (handle.key == lit) HANDLE_LIT else base
            val shown = colour.copy(alpha = colour.alpha * fade * handle.endOn)
            // A face's arrow has a black outline a pixel wide round it, drawn first, so it reads on any face, a picked one
            // too; the move handle's parts and rings have none.
            if (outlined(handle)) outline(handle, Color.Black.copy(alpha = shown.alpha), handle.key == lit, OVERLAY_OUTLINE.toPx() * 2)
            draw(handle, shown, handle.key == lit)
            // A handle whose size a locked parameter gives shows the closed lock beside its head, always, so it is
            // seen to be locked before it is dragged; in the standard text colour, outlined as text on the model is.
            if ((handle.grab as? Grab.Along)?.handle?.locked != null) drawBeside(lock, handle, colors.onSurface, shown.alpha, left = false)
            // A handle whose drag keeps a constraint (a prism's Regular) shows that constraint's icon at its head's other side.
            if ((handle.grab as? Grab.Along)?.handle?.held != null) drawBeside(regular, handle, colors.onSurface, shown.alpha, left = true)
        }
        // The origin the move handle stands on, where its point does not show.
        val pivot = drawn.firstOrNull { (it.grab as? Grab.Along)?.handle?.movesOrigin == true }?.origin
        if (pivot != null && drawn.none { it.grab is Grab.Centre }) drawCircle(colors.onSurface, PIVOT.toPx(), pivot)
    }
    // Every handle drawn is there to be found: one under the pointer shows whole, however near the others are.
    SideEffect { grips.now = Grips(drawnNow, actions) { Seen(camera(), width, height) } }
    DisposableEffect(grips) { onDispose { grips.now = null } }
    // Each handle, named where a press takes it, for whatever reads the view without seeing it: which are drawn read by
    // value, so the view turned composes them again only where one comes into view or leaves it; where, as laid out.
    val keys = remember(projected, camera) { derivedStateOf(structuralEqualityPolicy()) { drawnNow().map { it.key } } }.value
    val lockedKeys = handles.filter { it.locked != null }.map { it.key }.toSet()
    val heldSaid = handles.mapNotNull { handle -> handle.held?.let { handle.key to it } }.toMap()
    val grip = with(density) { GRIP.toPx() }
    keys.forEach { key ->
        val place = {
            val at = drawnNow().firstOrNull { it.key == key }?.grip
            at?.let { IntOffset((it.x - grip / 2).roundToInt(), (it.y - grip / 2).roundToInt()) } ?: IntOffset(OFF_VIEW, OFF_VIEW)
        }
        val locked = key in lockedKeys
        Box(
            Modifier.offset { place() }.size(GRIP).testTag("$DRAG_HANDLE:$key")
                .semantics { contentDescription = (if (locked) "$key$LOCKED_SAYS" else key) + heldSaid[key]?.let { ", $it" }.orEmpty() },
        )
    }
}

/**
 * [icon], a state of [handle] (the closed lock, a constraint held), beside its head on its right as seen, or its
 * [left], [colour] at [alpha], with a black edge a pixel wide round it so it reads on any face, as text on the model has.
 */
private fun DrawScope.drawBeside(icon: Painter, handle: DrawnHandle, colour: Color, alpha: Float, left: Boolean) {
    val (from, to) = handle.shaft ?: return
    val side = LOCK_SIDE.toPx()
    val way = (to - from).let { if (it.getDistance() == 0f) Offset(0f, -1f) else it / it.getDistance() }
    // Square to the arrow, on its right or left as seen, a little past the head.
    val beside = Offset(-way.y, way.x).let { if ((it.x < 0f) != left) -it else it }
    val centre = to + beside * (side * LOCK_BESIDE) + way * (side / 2)
    val corner = centre - Offset(side / 2, side / 2)
    val edge = OVERLAY_OUTLINE.toPx()
    val black = ColorFilter.tint(Color.Black.copy(alpha = alpha))
    listOf(Offset(edge, 0f), Offset(-edge, 0f), Offset(0f, edge), Offset(0f, -edge)).forEach { nudge ->
        translate(corner.x + nudge.x, corner.y + nudge.y) {
            with(icon) { draw(androidx.compose.ui.geometry.Size(side, side), colorFilter = black) }
        }
    }
    translate(corner.x, corner.y) {
        with(icon) { draw(androidx.compose.ui.geometry.Size(side, side), colorFilter = ColorFilter.tint(colour.copy(alpha = alpha))) }
    }
}

/** What a locked handle's description says after its key: that it is drawn with the closed lock. */
val LOCKED_SAYS: String get() = Language.spoken.locked()

// An icon beside a handle's head, a lock or a constraint held: this big, its middle this many of its sides off the head.
private val LOCK_SIDE = 14.dp
private const val LOCK_BESIDE = 0.9f

/** Whether [handle] is a part of the move handle, which the model view draws: an arrow, a square or its cube. */
internal fun inGizmo(handle: DrawnHandle): Boolean = when (val grab = handle.grab) {
    is Grab.Along -> grab.handle.movesOrigin
    is Grab.Across, is Grab.Centre -> true
    is Grab.Ring -> false
}

/**
 * How far from [eye] [handle] stands in the model, as its parts are ordered by: an arrow at its middle, a square of the
 * move handle at its middle between its two arrows, and the origin's cube and a ring at the handle's origin.
 */
private fun depthOf(handle: DrawnHandle, eye: Vec3): Double {
    val at = when (val grab = handle.grab) {
        is Grab.Along -> grab.handle.at + grab.handle.direction.normalized() * HALF_AXIS
        is Grab.Across -> grab.first.at + (grab.first.direction.normalized() + grab.second.direction.normalized()) * SQUARE_MIDDLE
        is Grab.Centre -> grab.arrows.firstOrNull()?.at ?: return 0.0
        is Grab.Ring -> grab.handle.at
    }
    return at.distanceTo(eye)
}

// Where along its axes, as shares of an arrow's reach, an arrow's middle and a square's middle stand: the order is all
// that matters, so one length serves every view.
private const val HALF_AXIS = 0.5
private const val SQUARE_MIDDLE = 0.25

/** How the handles are seen: by [camera], in a [width] by [height] image. */
internal class Seen(val camera: Camera, val width: Int, val height: Int)

/** The handles drawn now, what dragging them does, and how they are seen: each as the view is when asked. */
internal class Grips(private val drawnNow: () -> List<DrawnHandle>, val actions: HandleActions, private val seenNow: () -> Seen) {
    val drawn: List<DrawnHandle> get() = drawnNow()
    val seen: Seen get() = seenNow()
}

// Where a handle gone from the view since its name was composed stands meanwhile: well off it.
private const val OFF_VIEW = -100_000

/** The handles the view shows now, for the pointer to find before anything else in the view; none while none show. */
class HandleGrips {
    internal var now: Grips? = null

    // The handle held pressed, until it is let go.
    internal var held: HandleHeld? = null

    /** A second finger came down: the handle held stays where it was dragged to, and is not clicked. */
    fun giveWay() {
        held?.giveWay()
        held = null
    }
}

/**
 * The pointer over [session]'s handles, ahead of everything in the view this is on: lighting the one it is on, and
 * holding one pressed until it is let go. It sees each step before what is under it does, and takes those that are
 * the handles', so the model, sizes and marks under a handle never do.
 */
@Composable
fun Modifier.handleGrips(session: Session, grips: HandleGrips): Modifier {
    // The last click let go, so a handle its first click brought under the pointer leaves the second to the model, which
    // counts the two as a double click (regression case 294); the handle still shows at once.
    val lastClick = remember { arrayOfNulls<LetGo>(1) }
    return pointerSteps(session to grips, PointerEventPass.Initial) { step ->
        val reach = HIT.toPx()
        grips.held?.let { held ->
            if (!held.on(step)) return@pointerSteps
            grips.held = null
            // A drag let go is no click: a press straight after it, where the handle it moved now stands, takes the
            // handle again, never pairing with it as a double click (report 576).
            lastClick[0] = held.letGo?.let { LetGo(step.position, it, held.key).takeIf { !held.moved } }
            session.view.overHandle = grips.now?.let { handleAt(session, it, step.position, reach) }?.key
            return@pointerSteps
        }
        val now = grips.now
        // An extrusion's arrow held from its start follows every move of the pointer; a press is the view's, to turn it
        // or, let go where it went down, to set the distance.
        session.view.startingHold?.let { held ->
            val moves = (step.kind == StepKind.MOVE || step.kind == StepKind.ENTER) && !step.pressed && !step.buttons.areAnyPressed
            takesMoves = moves
            if (moves) now?.let { held.on(step, it) } else held.pause()
            return@pointerSteps
        }
        // Only a handle shown now: those composed last stand until the next frame replaces them, however late it comes.
        // A step another took first is a pinch's, over the whole view.
        val on = now?.takeIf { !step.consumed }
            ?.let { handleAt(session, it, step.position, reach) }?.takeIf { stillShown(session, it.grab) }
        when (step.kind) {
            StepKind.MOVE, StepKind.ENTER -> {
                session.view.overHandle = on?.key
                // The model under a handle is not what the pointer is on.
                takesMoves = on != null
            }
            StepKind.EXIT -> {
                session.view.overHandle = null
                takesMoves = false
            }
            StepKind.RELEASE -> if (!step.consumed) lastClick[0] = LetGo(step.position, step.uptimeMillis, null)
            StepKind.PRESS -> {
                val second = lastClick[0]?.pairs(on?.key, step, viewConfiguration) == true
                val taken = on?.takeIf { step.buttons.isPrimaryPressed && !second }
                if (now != null && taken != null) {
                    step.consume()
                    claim()
                    grips.held = HandleHeld.of(HoldStart(session, taken.key, step, DEAD_ZONE.toPx(), viewConfiguration), taken.grab, now)
                }
            }
            else -> Unit
        }
    }
}

/**
 * The handle at [position], within [reach], unless a point of a selected sketch is there too: the point is the smaller
 * target and the one a click there is for (CON-03), so it is lit and picked, and the rest of the handle still grabs it
 * (a point drawn on the move handle's arrow at the sketch's origin could otherwise never be picked).
 */
private fun handleAt(session: Session, grips: Grips, position: Offset, reach: Float): DrawnHandle? {
    val seen = grips.seen
    val on = grabAt(grips.drawn, position, reach, seen) ?: return null
    return on.takeIf { selectedSketchPointUnder(session, seen.camera, seen.width to seen.height, position, reach) == null }
}

/**
 * Whether the handle [key] is shown as [session] stands now, not only as the last frame drew it: what is picked may have
 * changed since, the handles with it (Support Wabeco, 2026-11-25: a press where a face's handle had stood, nothing picked
 * any more, was taken by the handle while the window's frames came late). Asked only where the pointer is on a handle.
 */
private fun stillShown(session: Session, grab: Grab): Boolean {
    val shown = handlesShown(session)?.second?.mapTo(HashSet()) { it.key } ?: return false
    val held = when (grab) {
        is Grab.Along -> listOf(grab.handle)
        is Grab.Across -> listOf(grab.first, grab.second)
        is Grab.Centre -> grab.arrows
        is Grab.Ring -> listOf(grab.handle)
    }
    return held.all { it.key in shown }
}

/** Whether this takes hold of the move handle: one of its arrows, its squares, its origin point. */
private fun Grab.moves(): Boolean = when (this) {
    is Grab.Along -> handle.movesOrigin
    is Grab.Across, is Grab.Centre -> true
    is Grab.Ring -> false
}

/** Where and when a click was let go, and the handle that took it, if one did. */
private class LetGo(val where: Offset, val at: Long, val handle: String?) {
    /** Whether [press], on the handle [on] if any, is the second click of a double click this let go, on what was there first. */
    fun pairs(on: String?, press: PointerStep, configuration: ViewConfiguration): Boolean =
        on != handle && press.uptimeMillis - at <= configuration.doubleTapTimeoutMillis &&
            (press.position - where).getDistance() <= configuration.touchSlop
}

/** How a hold began: [session]'s handle [key] pressed at [down], dragging past [deadZone], as [configuration] times clicks. */
internal class HoldStart(
    val session: Session,
    val key: String,
    val down: PointerStep,
    val deadZone: Float,
    val configuration: ViewConfiguration,
)

/**
 * A handle held pressed at [down] until it is let go, every step of it taken, the release too, so nothing under it
 * takes them as its own: once the pointer has moved past [deadZone] it drags, [drag] given each step, once a frame,
 * as one edit of [session]. Another button pressed while it is held changes nothing.
 */
internal abstract class HandleHeld(start: HoldStart) {
    val session = start.session
    val key = start.key
    val down = start.down
    private val deadZone = start.deadZone
    private val configuration = start.configuration

    var moved = false
        private set

    /** When it was let go, once it was. */
    var letGo: Long? = null
        private set

    /** Drags it to [step]'s place. */
    abstract fun drag(step: PointerStep)

    /** Let go at [release], having [moved] or not. */
    open fun done(release: PointerStep) = Unit

    /** Before a drag that [moved] ends, as it is let go: what it sets is set where it stands. */
    open fun ending() = Unit

    /** Takes [step]: whether the hold is over. */
    fun on(step: PointerStep): Boolean {
        when (step.kind) {
            StepKind.MOVE -> {
                if (!moved && (step.position - down.position).getDistance() > deadZone) {
                    moved = true
                    session.beginGesture()
                }
                if (moved) {
                    drag(step)
                    session.view.handleSteps++
                }
            }
            StepKind.RELEASE -> if (!step.pressed) {
                end(step)
                return true
            }
            else -> Unit
        }
        return false
    }

    private fun end(step: PointerStep) {
        if (moved) ending()
        session.view.dragging = null
        if (moved) session.endGesture()
        letGo = step.uptimeMillis
        done(step)
    }

    // Whether it ended for a second finger, not let go.
    private var gaveWay = false

    /** Ends the hold where it stands, without a click. */
    fun giveWay() {
        gaveWay = true
        end(down)
    }

    /**
     * Whether, let go at [release] without having moved, it was a click the handle takes: one quick enough, and not one
     * the model under it takes first (report 345).
     */
    fun clicked(release: PointerStep, actions: HandleActions): Boolean =
        !moved && !gaveWay && release.uptimeMillis - down.uptimeMillis <= configuration.longPressTimeoutMillis &&
            !actions.model(down.position, release.uptimeMillis, release.keyboardModifiers.addsToSelection)

    companion object {
        /**
         * The hold of [grab] as [start] took it; null where it takes nothing. The move handle of what is placed by its own
         * origin opens the move tool first: what it does is applied or cancelled as the tool's is.
         */
        fun of(start: HoldStart, grab: Grab, now: Grips): HandleHeld? {
            if (grab.moves()) start.session.openOriginMove()
            return when (grab) {
                is Grab.Along -> HeldAlong(start, grab, now)
                is Grab.Across -> HeldAcross.of(start, grab, now)
                is Grab.Centre -> HeldCentre.of(start, grab, now)
                is Grab.Ring -> HeldRing.of(start, grab, now)
            }
        }
    }
}

/** [this] setting of numbers, or nothing where any of [handles] would set a locked parameter. */
private fun ((List<Change>) -> Unit).unlessLocked(handles: List<Handle>): (List<Change>) -> Unit =
    if (handles.any { it.locked != null }) ({}) else this

/** What a drag sets, each time it changes: [set] the numbers, or back where the drag began, nothing. */
internal class Setting(private val session: Session, private val set: (List<Change>) -> Unit) {
    private var last: List<Change>? = null

    fun to(next: List<Change>?) {
        if (next == last) return
        last = next
        if (next == null) session.backToGestureStart() else set(next)
    }
}

/**
 * The arrow [grab] held: dragged along itself past the dead zone, the point of its line taken staying under the pointer
 * however the line runs away from the eye; or a click that picks it.
 */
private class HeldAlong(begun: HoldStart, grab: Grab.Along, private val now: Grips) : HandleHeld(begun) {
    private val actions = now.actions

    private val arrow = AlongArrow(grab)
    private val pressed = grab.handle
    private val start = pressed.length

    // Where on its line, in its own lengths, the press took it; null where the line is seen end on there.
    private val taken = arrow.at(begun.down.position, now.seen)
    private val setting = Setting(session, if (pressed.locked != null) ({}) else actions.set)

    // Where a blend after the face it moves stops the drag, found as the drag goes; read as the drag begins.
    private val blendStop by lazy { session.dragStopOf(pressed) }

    // Where the pointer last asked it to go.
    private var asked = start

    init {
        session.view.dragging = LiveDrag(pressed, start, Snap.ZOOM)
    }

    override fun drag(step: PointerStep) {
        val snap = snapOf(step)
        // A pointer past where the line meets the horizon, or one along the eye's sight of it, leaves it where it was.
        val here = arrow.at(step.position, now.seen) ?: return
        asked = arrow.lengthAt(here - (taken ?: return), step.position, now.seen, snap)
        to(asked, snap)
    }

    private fun to(wanted: Double, snap: Snap) {
        val length = blendStop?.kept(session, wanted) ?: wanted
        // A locked parameter's size stays as it is, and says so, however far it is dragged.
        session.view.dragging = LiveDrag(pressed, if (pressed.locked != null) start else length, snap)
        setting.to(if (length == start || pressed.locked != null) null else pressed.drag(length))
    }

    override fun ending() {
        session.view.dragging?.let { to(asked, it.snap) }
        blendStop?.drop()
    }

    override fun done(release: PointerStep) {
        if (moved && pressed.locked != null) session.view.unlockOffer = Unlocking.OfParameter(pressed.locked)
        // A click picks the handle for a target; a press held still and let go is no click, and changes nothing.
        if (clicked(release, actions)) actions.pick(listOf(pressed))
    }
}

/** The arrow [grab] as it is dragged along itself, from the length it had as it was taken. */
internal class AlongArrow(grab: Grab.Along) {
    val handle = grab.handle

    // Which way it runs on the screen, as it was taken.
    private val along = grab.screen
    private val line = LineSeen(handle.at, handle.direction)

    /** Where on its line, in its own lengths, [pointer] is as [seen]; null where the line is seen end on there. */
    fun at(pointer: Offset, seen: Seen): Double? = line.at(pointer, seen)

    /** The length it is dragged to, [travelled] along its line with the pointer now at [pointer], snapped as [snap] says. */
    fun lengthAt(travelled: Double, pointer: Offset, seen: Seen, snap: Snap): Double {
        // In steps of about a pixel where the pointer is, however much nearer or farther from the eye than the press.
        val perPixel =
            line.at(pointer, seen)?.let { here -> line.at(pointer + along.along, seen)?.let { abs(it - here) } }?.takeIf { it > 0.0 }
                ?: (1.0 / along.pixelsPerMillimetre)
        val stepped = stepFor(perPixel, snap)
        // The change of the number it sets snaps, not the size: back where it was pressed, the size is exactly what it was.
        // A size never goes below one step; a position goes where it is dragged; neither past where what it moves stops.
        return handle.keptFromNothing(steppedLength(handle, handle.length + travelled, stepped), stepped)
    }
}

/**
 * The move handle's origin point [grab] held: past the dead zone, the origin goes where the pointer takes it across the
 * view, each coordinate snapped as an arrow's is, and exactly onto a corner or an edge of anything else the pointer
 * comes within a few pixels of, all three coordinates as one edit; a click waits for the place to bring it to.
 */
private class HeldCentre private constructor(
    start: HoldStart,
    private val arrows: List<Handle>,
    private val now: Grips,
    private val plane: PlaneSeen,
    private val from: Vec3,
    private val millimetresPerPixel: Double,
) : HandleHeld(start) {
    private val setting = Setting(session, now.actions.set.unlessLocked(arrows))
    private var snappedOnto: SnapTarget? = null

    init {
        session.view.dragging = held(arrows.map { it.length }, Snap.ZOOM)
    }

    private fun held(lengths: List<Double>, snap: Snap) =
        arrows.zip(lengths).reversed().fold(null as LiveDrag?) { across, (arrow, length) -> LiveDrag(arrow, length, snap, across) }

    override fun drag(step: PointerStep) {
        val at = step.position
        val snap = snapOf(step)
        snappedOnto = now.actions.snap(at)
        session.view.draggedOnto = snappedOnto
        val onto = snappedOnto?.point
        val lengths = if (onto != null) {
            arrows.map { it.lengthReaching(onto) }
        } else {
            val to = plane.at(at) ?: return
            val stepped = stepFor(millimetresPerPixel, snap)
            arrows.map { it.length + stepped((to - from) dot it.direction, stepped) }
        }
        session.view.dragging = held(lengths, snap)
        // Dropped on a corner or an edge, exactly there, to the micrometre; else to the step.
        val write: (Double) -> String = if (onto != null) ({ Units.shown.length(it) }) else ::startingSize
        val unchanged = arrows.zip(lengths).all { (arrow, length) -> length == arrow.length }
        setting.to(if (unchanged) null else arrows.zip(lengths).flatMap { (arrow, length) -> arrow.drag(length, write).orEmpty() })
    }

    override fun done(release: PointerStep) {
        session.view.draggedOnto = null
        if (clicked(release, now.actions)) now.actions.pick(arrows)
        snappedOnto?.takeIf { moved }?.let { now.actions.snapped(arrows, it) }
    }

    companion object {
        fun of(start: HoldStart, grab: Grab.Centre, now: Grips): HandleHeld? {
            val arrows = grab.arrows
            val camera = now.seen.camera
            val plane = PlaneSeen(arrows.first().at, camera.facing, now.seen)
            val from = plane.at(start.down.position) ?: return null
            val perPixel = gizmoReach(arrows.first(), camera, now.seen.width, now.seen.height, 1f) ?: return null
            return HeldCentre(start, arrows, now, plane, from, perPixel)
        }
    }
}

/**
 * The move handle's square [grab] held: past the dead zone, the origin goes where the pointer takes the point of the
 * square's plane it was pressed on, each coordinate snapped as an arrow's is, as one edit.
 */
private class HeldAcross private constructor(
    start: HoldStart,
    grab: Grab.Across,
    now: Grips,
    private val plane: PlaneSeen,
    private val from: Vec3,
    private val millimetresPerPixel: Double,
) : HandleHeld(start) {
    private val first = grab.first
    private val second = grab.second
    private val setting = Setting(session, now.actions.set.unlessLocked(listOf(first, second)))

    init {
        session.view.dragging = LiveDrag(first, first.length, Snap.ZOOM, LiveDrag(second, second.length, Snap.ZOOM))
    }

    override fun drag(step: PointerStep) {
        val to = plane.at(step.position) ?: return
        val snap = snapOf(step)
        val stepped = stepFor(millimetresPerPixel, snap)
        val (a, b) = listOf(first, second).map { it.length + stepped((to - from) dot it.direction, stepped) }
        session.view.dragging = LiveDrag(first, a, snap, LiveDrag(second, b, snap))
        setting.to(if (a == first.length && b == second.length) null else first.drag(a).orEmpty() + second.drag(b).orEmpty())
    }

    companion object {
        fun of(start: HoldStart, grab: Grab.Across, now: Grips): HandleHeld? {
            val (first, second) = grab.first to grab.second
            val plane = PlaneSeen(first.at, (first.direction cross second.direction).normalized(), now.seen)
            val from = plane.at(start.down.position) ?: return null
            val perPixel = gizmoReach(first, now.seen.camera, now.seen.width, now.seen.height, 1f) ?: return null
            return HeldAcross(start, grab, now, plane, from, perPixel)
        }
    }
}

/**
 * The move tool's ring [grab] held: past the dead zone, the angle follows the pointer round the ring's axis, from where
 * it was pressed, snapped to whole steps of a degree as Ctrl and Shift say, as one edit of the move; a click picks the
 * ring, its angle open for typing.
 */
private class HeldRing private constructor(
    start: HoldStart,
    private val pressed: Handle,
    private val now: Grips,
    private val plane: PlaneSeen,
    from: Vec3,
) : HandleHeld(start) {
    private val setting = Setting(session, now.actions.set.unlessLocked(listOf(pressed)))
    private var turned = 0.0
    private var last = from

    init {
        session.view.dragging = LiveDrag(pressed, pressed.length, Snap.ZOOM)
    }

    override fun drag(step: PointerStep) {
        val to = plane.at(step.position)?.minus(pressed.at) ?: return
        // Each step's turn added on, so a drag past half a turn goes on round rather than jumping back.
        turned += atan2((last cross to) dot pressed.direction.normalized(), last dot to) * DEGREES_PER_RADIAN
        last = to
        val snap = snapOf(step)
        val length = pressed.length + stepped(turned, angleStepOf(snap))
        session.view.dragging = LiveDrag(pressed, length, snap)
        setting.to(if (length == pressed.length) null else pressed.drag(length))
    }

    override fun done(release: PointerStep) {
        if (clicked(release, now.actions)) now.actions.pick(listOf(pressed))
    }

    companion object {
        fun of(start: HoldStart, grab: Grab.Ring, now: Grips): HandleHeld? {
            val pressed = grab.handle
            val plane = PlaneSeen(pressed.at, pressed.direction, now.seen)
            val from = plane.at(start.down.position)?.minus(pressed.at) ?: return null
            return HeldRing(start, pressed, now, plane, from)
        }
    }
}

/** The step in degrees a ring's angle snaps to, as the keys held say. */
private fun angleStepOf(snap: Snap): Double = when (snap) {
    Snap.ZOOM -> ANGLE_STEP
    Snap.LARGE -> LARGE_ANGLE_STEP
    Snap.NONE -> FINE_ANGLE_STEP
}

/**
 * The plane through [origin] square to [normal], as [seen]: where the pointer at a place on the screen meets it; null
 * where its sight runs along the plane, or meets it only behind the eye, past the plane's horizon.
 */
private class PlaneSeen(val origin: Vec3, val normal: Vec3, val seen: Seen) {
    fun at(pointer: Offset): Vec3? {
        val ray = seen.camera.ray(pointer.x.toDouble(), pointer.y.toDouble(), seen.width, seen.height)
        val towards = ray.direction dot normal
        if (abs(towards) < GRAZING) return null
        val away = ((origin - ray.origin) dot normal) / towards
        return if (ahead(ray, away)) ray.origin + ray.direction * away else null
    }
}

/**
 * The line through [origin] along [direction], as a view sees it: how far along it, in [direction]'s own lengths, the
 * point of it nearest the sight through a place on the screen is; null where the sight runs along the line, or comes
 * nearest it only behind the eye, past where the line meets the horizon.
 */
private class LineSeen(val origin: Vec3, val direction: Vec3) {
    private val unit = direction.length

    fun at(pointer: Offset, seen: Seen): Double? {
        if (unit == 0.0) return null
        val way = direction / unit
        val ray = seen.camera.ray(pointer.x.toDouble(), pointer.y.toDouble(), seen.width, seen.height)
        val across = ray.direction dot way
        val apart = 1.0 - across * across
        if (apart < GRAZING) return null
        val from = ray.origin - origin
        val (onRay, onLine) = ray.direction dot from to (way dot from)
        if (!ahead(ray, (across * onLine - onRay) / apart)) return null
        return (onLine - across * onRay) / apart / unit
    }
}

/** Whether a point [away] along [ray] is one the view sees: ahead of the eye, as everything is in a parallel view. */
private fun ahead(ray: Ray, away: Double): Boolean = away.isFinite() && (ray.from.isInfinite() || away > 0.0)

/** The key of what [drag] holds: its arrow's name, or for two arrows held together, their square's. */
internal fun keyOf(drag: LiveDrag): String {
    if (drag.all.size == AXES_COUNT) return HandleName.ORIGIN_POINT
    val across = drag.across ?: return drag.handle.key
    return HandleName.MOVE_IN[AXES_COUNT - checkNotNull(drag.handle.gizmoAxis) - checkNotNull(across.handle.gizmoAxis)]
}

/** What a press takes hold of: one handle, dragged along its arrow, or a square of the move handle, across its plane. */
internal sealed interface Grab {
    class Along(val handle: Handle, val screen: ScreenHandle) : Grab

    /** The move handle's square across axis [normal], moving its origin along [first]'s and [second]'s axes together. */
    class Across(val normal: Int, val first: Handle, val second: Handle) : Grab

    /** The move handle's origin point, moving its origin along all three of its [arrows] at once. */
    class Centre(val arrows: List<Handle>) : Grab

    /** A ring of the move tool, turned round its [handle]'s axis. */
    class Ring(val handle: Handle) : Grab
}

/**
 * A handle as it is drawn, in pixels: what a press takes hold of, named [key]; the [origin] it stands on; its [shaft]
 * from one end to the other; the [outlines] filled at its foot and head, or its square; the [grip] where a press
 * surely takes it; how much of it [shown], as its square turns edge on, and drawn, as its arrow turns end on.
 */
internal class DrawnHandle(
    val grab: Grab,
    val key: String,
    val origin: Offset,
    val shaft: Pair<Offset, Offset>?,
    val outlines: List<List<Offset>>,
    val grip: Offset,
    val shown: Float = 1f,
    val endOn: Float = 1f,
    /** A ring's line, all the way round, as the screen shows it. */
    val ring: List<Offset> = emptyList(),
    /** The middle of the ball a part of the scale handle ends in, and how far round it the ball reaches, in pixels. */
    val ball: Pair<Offset, Float>? = null,
) {
    /** Whether it is the ball the scale handle's shafts stand round. */
    val isMiddle: Boolean get() = ball != null && shaft == null

    /** How far [point] is from this handle, in pixels: nothing on an outline, the shaft's middle line or a ring's line. */
    fun distanceTo(point: Offset): Float {
        if (ring.isNotEmpty()) return ring.edges().minOf { (a, b) -> distanceToSegment(point, a, b) }
        val toShaft = shaft?.let { (from, to) -> distanceToSegment(point, from, to) } ?: Float.MAX_VALUE
        val toOutline =
            outlines.minOfOrNull { if (inside(point, it)) 0f else it.edges().minOf { (a, b) -> distanceToSegment(point, a, b) } }
                ?: Float.MAX_VALUE
        val toBall = ball?.let { (at, reach) -> ((point - at).getDistance() - reach).coerceAtLeast(0f) } ?: Float.MAX_VALUE
        return minOf(toShaft, toOutline, toBall)
    }
}

/**
 * The handle [point] is on, within [reach] pixels, the nearest where several are. Where a face's arrow and the move
 * handle's lie together, the face's, the shorter, is taken, and a square only where no arrow is as near; on the move
 * handle's origin point, that point.
 */
private fun grabAt(handles: List<DrawnHandle>, point: Offset, reach: Float, seen: Seen): DrawnHandle? = handles
    .map { handle ->
        val behind = when (val grab = handle.grab) {
            is Grab.Across -> reach / 2
            // The origin point is taken over a face's arrow standing on it: it is where the pointer is aimed.
            is Grab.Centre -> -TIE
            is Grab.Ring -> 0f
            is Grab.Along -> if (grab.handle.gizmoAxis != null) TIE else 0f
        }
        Triple(handle, handle.distanceTo(point), behind)
    }
    .filter { (_, distance) -> distance <= reach }
    // Of two squares the pointer is on both of, the one nearer the eye there, the one drawn over the other.
    .minWithOrNull(compareBy({ (_, distance, behind) -> distance + behind }, { (handle) -> awayAt(handle, point, seen) }))?.first

/** How far from the eye the sight through [point] meets [handle]'s square; nothing for any other part of a handle. */
private fun awayAt(handle: DrawnHandle, point: Offset, seen: Seen): Double {
    val grab = handle.grab as? Grab.Across ?: return 0.0
    val plane = PlaneSeen(grab.first.at, (grab.first.direction cross grab.second.direction).normalized(), seen)
    return plane.at(point)?.let { seen.camera.ray(point.x.toDouble(), point.y.toDouble(), seen.width, seen.height).origin.distanceTo(it) }
        ?: Double.MAX_VALUE
}

/** The pointer's nearness to a face handle: the handle shows fully within [full] pixels of it, and is gone by [gone]. */
private class Nearness(val full: Float, val gone: Float) {
    fun of(pointer: Offset?, handle: DrawnHandle): Float {
        val distance = handle.distanceTo(pointer ?: return 0f)
        val t = ((gone - distance) / (gone - full)).coerceIn(0f, 1f)
        return t * t * (1 + 2 * (1 - t))
    }
}

/** [handles] as [seen], with the move handle's squares where its arrows are. */
internal fun Density.drawnHandles(handles: List<Handle>, seen: Seen): List<DrawnHandle> {
    val (arrow, gizmo) = FACE_ARROW.toPx() to GIZMO_LENGTH.toPx()
    val rings = handles.filter { it.ring }.mapNotNull { ring(it, seen, gizmo * RING_SHARE) }
    val along = handles.filter { !it.ring }.mapNotNull { handle ->
        val screen = onScreen(handle, seen.camera, seen.width, seen.height) ?: return@mapNotNull null
        if (handle.scales && handle.gizmoAxis == ALONG_ITS_NORMAL) {
            return@mapNotNull DrawnHandle(
                Grab.Along(handle, screen),
                handle.key,
                screen.at,
                null,
                emptyList(),
                screen.at,
                ball =
                screen.at to BALL.toPx(),
            )
        }
        if (handle.gizmoAxis == null) faceHandle(handle, screen, seen, arrow) else gizmoArrow(handle, screen, seen, gizmo)
    }
    // A square for each plane of two of the move handle's arrows, where both drag.
    val arrows = handles.filter { it.movesOrigin && it.drags }.associateBy { checkNotNull(it.gizmoAxis) }
    val squares = (0 until AXES_COUNT).mapNotNull { normal ->
        val (a, b) = (normal + 1) % AXES_COUNT to (normal + 2) % AXES_COUNT
        val first = arrows[minOf(a, b)] ?: return@mapNotNull null
        val second = arrows[maxOf(a, b)] ?: return@mapNotNull null
        square(Grab.Across(normal, first, second), seen, gizmo)
    }
    // The point the three arrows stand on, where all three drag.
    val centre = (0 until AXES_COUNT).mapNotNull { arrows[it] }.takeIf { it.size == AXES_COUNT }?.let { centre(it, seen) }
    return rings + along + squares + listOfNotNull(centre)
}

/**
 * A ring of the move tool: a circle round [handle]'s axis through where it stands, [radius] pixels across as seen
 * square on, so the same size at any zoom; drawn as the screen shows it, an ellipse turning to a line edge on.
 */
private fun ring(handle: Handle, seen: Seen, radius: Float): DrawnHandle? {
    val camera = seen.camera
    fun pixel(point: Vec3) = camera.project(point, seen.width, seen.height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val reach = gizmoReach(handle, camera, seen.width, seen.height, radius) ?: return null
    val u = handle.direction.anyPerpendicular().normalized()
    val v = handle.direction.normalized() cross u
    val line = (0 until RING_POINTS).mapNotNull { step ->
        val turn = 2 * PI * step / RING_POINTS
        pixel(handle.at + (u * cos(turn) + v * sin(turn)) * reach)
    }
    // A ring some of which the eye cannot see is not drawn.
    val centre = pixel(handle.at)?.takeIf { line.size == RING_POINTS } ?: return null
    return DrawnHandle(Grab.Ring(handle), handle.key, centre, null, emptyList(), line[0], ring = line)
}

/**
 * The move handle's origin point: a small cube about where its [arrows] stand, lying in the model as they do, its faces
 * square to the axes, the same size on the screen at any zoom; the faces of it turned to the eye, as the screen shows them.
 */
internal fun Density.centre(arrows: List<Handle>, seen: Seen): DrawnHandle? {
    val origin = arrows.first().at
    val camera = seen.camera
    fun pixel(point: Vec3) = camera.project(point, seen.width, seen.height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val at = pixel(origin) ?: return null
    val half = gizmoReach(arrows.first(), camera, seen.width, seen.height, CENTRE_HALF.toPx()) ?: return null
    // Each face square to an axis, on the side of it the eye is: its corners, around it.
    val towards = if (camera.orthographic) camera.facing else (camera.eye - origin).normalized()
    // Square to the arrows, as the thing they move is turned.
    val axes = arrows.map { it.direction }.takeIf { it.size == AXIS_DIRECTIONS.size } ?: AXIS_DIRECTIONS
    val faces = axes.map { axis ->
        val side = if ((axis dot towards) >= 0.0) 1.0 else -1.0
        val (u, v) = axes.filter { it != axis }
        listOf(u + v, u - v, -u - v, -u + v).map { corner -> pixel(origin + (axis * side + corner) * half) }
    }
    val drawn = faces.filter { corners -> corners.all { it != null } }.map { corners -> corners.map { it!! } }
    return drawn.takeIf { it.size == faces.size }?.let { DrawnHandle(Grab.Centre(arrows), HandleName.ORIGIN_POINT, at, null, it, at) }
}

/**
 * A face's handle: an arrow from [screen]'s foot, [length] pixels long seen square on and shorter as it turns towards
 * or away from the eye, as a thing that long in the model would be, with a square at its foot lying
 * on the face. Its head is never longer than a share of it.
 */
private fun Density.faceHandle(handle: Handle, screen: ScreenHandle, seen: Seen, length: Float): DrawnHandle {
    val seenLength = seenLengthOf(handle, seen, length) ?: length
    val tip = screen.at + screen.along * seenLength
    val head = minOf(HEAD.toPx(), seenLength * FACE_HEAD_SHARE)
    val foot = footOf(handle, seen.camera, seen.width, seen.height, FOOT_SQUARE.toPx())
    return DrawnHandle(
        Grab.Along(handle, screen),
        handle.key,
        screen.at,
        screen.at to tip,
        listOfNotNull(foot, head(tip, screen.along, head, head / 2)),
        screen.at + screen.along * (seenLength / 2),
    )
}

/**
 * How long on the screen an arrow along [handle] is that is [length] pixels long seen square on: as far as the model
 * length that many pixels across the screen at its foot reaches along it; null where that is not in front of the eye.
 */
internal fun seenLengthOf(handle: Handle, seen: Seen, length: Float): Float? {
    val camera = seen.camera
    val reach = gizmoReach(handle, camera, seen.width, seen.height, length) ?: return null
    val foot = camera.project(handle.at, seen.width, seen.height)?.pixel
    val tip = camera.project(handle.at + handle.direction.normalized() * reach, seen.width, seen.height)?.pixel
    return if (foot == null || tip == null) null else (tip - foot).length.toFloat()
}

/** An arrow of the move handle, as moonshine draws its gizmo's: [length] pixels from its origin seen square on. */
private fun Density.gizmoArrow(handle: Handle, screen: ScreenHandle, seen: Seen, length: Float): DrawnHandle? {
    val camera = seen.camera
    val from = screen.at
    // One seen too nearly end on is too short to draw or hold.
    val to = gizmoReach(handle, camera, seen.width, seen.height, length)
        ?.let { reach -> camera.project(handle.at + handle.direction * reach, seen.width, seen.height)?.pixel }
        ?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        ?.takeIf { (it - from).getDistance() >= maxOf(length * GIZMO_SHORTEST, GIZMO_SHORTEST_PIXELS.toPx()) }
        ?: return null
    val unit = (to - from) / (to - from).getDistance()
    val facing = abs(handle.direction dot camera.facing).toFloat()
    return DrawnHandle(
        Grab.Along(handle, screen),
        handle.key,
        from,
        from + (to - from) * GIZMO_SHAFT_FROM to to,
        listOf(head(to, unit, (to - from).getDistance() * (1 - GIZMO_HEAD_FROM), GIZMO_HEAD_HALF_WIDTH.toPx())).takeUnless {
            handle.scales
        }.orEmpty(),
        from + (to - from) * GIZMO_GRIP_AT,
        endOn = if (facing > END_ON_FACING) END_ON_ALPHA else 1f,
        ball = (to to BALL.toPx()).takeIf { handle.scales },
    )
}

/**
 * The move handle's square [across], between its two arrows, as moonshine's, [length] being an arrow's on the screen:
 * from a fifth to nearly half an arrow's length out along each; put away seen edge on, fading in as it turns to the
 * viewer.
 */
private fun square(across: Grab.Across, seen: Seen, length: Float): DrawnHandle? {
    val (first, second, camera) = Triple(across.first, across.second, seen.camera)
    val facing = abs((first.direction cross second.direction).normalized() dot camera.facing)
    val shown = ((facing - PLANE_EDGE_ON) / (PLANE_FADED_IN - PLANE_EDGE_ON)).coerceIn(0.0, 1.0).toFloat()
    val reach = gizmoReach(first, camera, seen.width, seen.height, length)?.takeIf { shown > 0f } ?: return null
    val (u, v) = first.direction * reach to second.direction * reach
    val middle = (SQUARE_FROM + SQUARE_TO) / 2
    // Its origin, its middle, then its corners.
    val points = listOf(
        0.0 to 0.0,
        middle to middle,
        SQUARE_FROM to SQUARE_FROM,
        SQUARE_TO to SQUARE_FROM,
        SQUARE_TO to SQUARE_TO,
        SQUARE_FROM to SQUARE_TO,
    ).map { (a, b) ->
        camera.project(first.at + u * a + v * b, seen.width, seen.height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    }
    val placed = points.filterNotNull().takeIf { it.size == points.size } ?: return null
    return DrawnHandle(across, HandleName.MOVE_IN[across.normal], placed[0], null, listOf(placed.drop(2)), placed[1], shown)
}

/** Draws [handle] in [colour], its shaft wider and its fills stronger where [lit]. */
private fun DrawScope.draw(handle: DrawnHandle, colour: Color, lit: Boolean) {
    val ball = handle.ball
    when (val grab = handle.grab) {
        is Grab.Ring -> drawPath(pathOf(handle.ring), colour, style = Stroke((GIZMO_SHAFT * if (lit) LIT_WIDER else 1f).toPx()))
        is Grab.Across, is Grab.Centre -> if (ball != null) drawBall(handle, ball, colour, lit) else drawFaces(handle.outlines, colour, lit)
        is Grab.Along -> if (ball !=
            null
        ) {
            drawBall(handle, ball, colour, lit)
        } else {
            drawArrow(handle, grab.handle.gizmoAxis != null, colour, lit)
        }
    }
}

/** The ball at the end of [handle]'s shaft, or the ringed one in the middle of them all. */
private fun DrawScope.drawBall(handle: DrawnHandle, ball: Pair<Offset, Float>, colour: Color, lit: Boolean) {
    val (at, reach) = ball
    handle.shaft?.let { (from, to) -> drawLine(colour, from, to, GIZMO_SHAFT.toPx() * if (lit) LIT_WIDER else 1f) }
    if (handle.isMiddle) {
        val edge = SQUARE_EDGE.toPx()
        drawCircle(colour.copy(alpha = colour.alpha * if (lit) SQUARE_LIT_FILL else SQUARE_FILL), reach, at)
        drawCircle(colour, reach - edge / 2, at, style = Stroke(edge))
    } else {
        drawCircle(colour, reach, at)
    }
}

/** A square, or the faces of the origin's cube, each filled a little more than the last so the cube reads as one. */
private fun DrawScope.drawFaces(outlines: List<List<Offset>>, colour: Color, lit: Boolean) = outlines.forEachIndexed { index, outline ->
    val path = pathOf(outline)
    val fill = (if (lit) SQUARE_LIT_FILL else SQUARE_FILL) * (1 + index * CUBE_SHADING)
    drawPath(path, colour.copy(alpha = colour.alpha * fill.coerceAtMost(1f)))
    drawPath(path, colour, style = Stroke(SQUARE_EDGE.toPx()))
}

/** An arrow: the move handle's, of its [gizmo], or a face's own, which has a foot where it stands. */
private fun DrawScope.drawArrow(handle: DrawnHandle, gizmo: Boolean, colour: Color, lit: Boolean) {
    val head = handle.outlines.last()
    // The shaft runs to the middle of the head's back edge.
    handle.shaft?.let { (from, _) ->
        drawLine(colour, from, (head[1] + head[2]) / 2f, (if (gizmo) GIZMO_SHAFT else SHAFT).toPx() * if (lit) LIT_WIDER else 1f)
    }
    drawPath(pathOf(head), colour)
    if (gizmo) return
    val foot = handle.outlines.dropLast(1).firstOrNull()?.let(::pathOf)
    if (foot == null) {
        drawCircle(colour, FOOT.toPx(), handle.origin)
    } else {
        drawPath(foot, colour.copy(alpha = colour.alpha * if (lit) FOOT_LIT_FILL else FOOT_FILL))
        drawPath(foot, colour, style = Stroke(SHAFT.toPx() / 2))
    }
}

/** An arrowhead with its tip at [tip], pointing along [unit], [length] long and [halfWidth] each side at its base. */
private fun head(tip: Offset, unit: Offset, length: Float, halfWidth: Float): List<Offset> {
    val base = tip - unit * length
    val square = Offset(-unit.y, unit.x) * halfWidth
    return listOf(tip, base + square, base - square)
}

private fun List<Offset>.edges(): List<Pair<Offset, Offset>> = indices.map { this[it] to this[(it + 1) % size] }

/** Whether [point] is inside the convex outline [corners], whichever way round they go. */
private fun inside(point: Offset, corners: List<Offset>): Boolean {
    val sides = corners.edges().map { (a, b) -> (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x) }
    return sides.all { it >= 0f } || sides.all { it <= 0f }
}

private fun distanceToSegment(point: Offset, from: Offset, to: Offset): Float {
    val along = to - from
    val squared = along.x * along.x + along.y * along.y
    if (squared == 0f) return (point - from).getDistance()
    val t = (((point - from).x * along.x + (point - from).y * along.y) / squared).coerceIn(0f, 1f)
    return (point - (from + along * t)).getDistance()
}

/** How the keys held while dragging snap the size. */
internal fun snapOf(step: PointerStep): Snap = when {
    step.keyboardModifiers.isShiftPressed -> Snap.NONE
    step.keyboardModifiers.isCtrlPressed -> Snap.LARGE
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
    val along = handle.lying ?: listOf(Vec3.X, Vec3.Y, Vec3.Z).minBy { abs(it dot normal) }
    val u = (along - normal * (along dot normal)).normalized()
    val v = normal cross u
    val corners = listOf(u + v, u - v, -u - v, -u + v).map { pixel(handle.at + it * half.toDouble()) }
    return corners.takeIf { list -> list.all { it != null } }?.map { it!! }
}

// A ring of the move tool is this share of an arrow's length across, well inside the arrows (report 610), drawn through
// so many points; its angle snaps to these steps of a degree, the large while Ctrl is held, the fine while Shift is.
private const val RING_SHARE = 0.6f
private const val RING_POINTS = 72
private const val ANGLE_STEP = 5.0
private const val LARGE_ANGLE_STEP = 15.0
private const val FINE_ANGLE_STEP = 0.1
private const val DEGREES_PER_RADIAN = 180 / PI

/** The length of the move handle's arrows on the screen, as moonshine's gizmo has them. */
val GIZMO_LENGTH = 85.dp

/** How far out, as a share of an arrow's length, a coordinate being typed stands: past its head. */
const val GIZMO_LABEL_AT = 1.25f

/** The colour a handle under the pointer, or held, lights whole in: white, every handle alike. */
internal val HANDLE_LIT = Color.White
internal const val LIT_WIDER = 1.3f

// The model's axes' colours, wherever an axis is drawn.
internal val X_AXIS = Color(0xFFE5534B)
internal val Y_AXIS = Color(0xFF57AB5A)
internal val Z_AXIS = Color(0xFF539BF5)

// The arrows in the model's axes' colours, as the view cube draws them; faded where one points at the viewer within
// this cosine, as moonshine fades its own.
internal val GIZMO_COLOURS = listOf(X_AXIS, Y_AXIS, Z_AXIS)

/** The model's axes, X, Y and Z, as unit directions. */
internal val AXIS_DIRECTIONS = listOf(Vec3.X, Vec3.Y, Vec3.Z)
internal const val AXES_COUNT = 3
internal const val END_ON_FACING = 0.97f
internal const val END_ON_ALPHA = 0.25f

// Each arrow's shaft from this share of its length to its head, which starts at that share; how wide and thick.
internal const val GIZMO_SHAFT_FROM = 0.15f
internal const val GIZMO_HEAD_FROM = 0.8f
internal val GIZMO_HEAD_HALF_WIDTH = 6.dp
internal val GIZMO_SHAFT = 3.dp

// Where on an arrow a press surely takes it, as a share of its length; an arrow shorter than a share of its full
// length, or than so many pixels, is seen too nearly end on to hold or draw.
private const val GIZMO_GRIP_AT = 0.62f
private const val GIZMO_SHORTEST = 0.3f
private val GIZMO_SHORTEST_PIXELS = 6.dp
private val PIVOT = 3.dp

// The move handle's origin point: a cube this far each way from the origin on the screen, each face it shows filled this
// much more than the one before.
internal val CENTRE_HALF = 6.dp
private const val CUBE_SHADING = 0.5f

// The scale handle's balls, at the ends of its shafts and where they stand: this far round their middles.
private val BALL = 6.dp

// The move handle's squares, as moonshine's: from this share of an arrow's length out to this one along each of its
// two arrows; put away within about 10° of edge on and faded in over the next few; filled this strongly, more lit.
internal const val SQUARE_FROM = 0.2
internal const val SQUARE_TO = 0.45
internal const val PLANE_EDGE_ON = 0.17
internal const val PLANE_FADED_IN = 0.3
internal const val SQUARE_FILL = 0.3f
internal const val SQUARE_LIT_FILL = 0.55f
internal val SQUARE_EDGE = 1.5.dp

// A ray this nearly along a square's plane meets it nowhere a drag can use.
private const val GRAZING = 1e-6

// Near the pointer only, a handle shows fully within the first distance of it and fades out by the second.
private val NEAR_FULL = 56.dp
private val NEAR_GONE = 150.dp

// How near a handle the pointer finds it; how many pixels nearer the move handle's arrow must be to win over a face's.
private val HIT = 9.dp
private const val TIE = 1.5f

// How far a handle reaches from its foot: its arrow, with room for its head.
val HANDLE_REACH = 44.dp

/** How long a face's arrow is on the screen. */
internal val FACE_ARROW = 34.dp

// The most of a face's arrow its head takes, seen short as it turns towards the eye.
private const val FACE_HEAD_SHARE = 0.45f
private val GRIP = 30.dp
internal val FOOT = 4.dp

// The square at a handle's foot: about this wide on the screen, filled this strongly, more lit.
private val FOOT_SQUARE = 12.dp
private const val FOOT_FILL = 0.35f
private const val FOOT_LIT_FILL = 0.6f
internal val SHAFT = 2.5.dp
private val HEAD = 11.dp

// How far a press must move before it drags: a click that wobbles a little changes nothing.
private val DEAD_ZONE = 4.dp

// A handle whose millimetre is shorter than this many pixels on screen is seen end on, and cannot be dragged along.
internal const val END_ON = 0.05f

/**
 * How long on the screen the picked face's arrow is drawn in a [width] by [height] view at [density]: its full length
 * seen square on, shorter turned to the eye; null where no face's arrow shows.
 */
fun Session.pickedFaceArrowLength(width: Int, height: Int, density: Density): Float? {
    val handle = handlesShown(this)?.second?.firstOrNull { it.gizmoAxis == null && !it.ring } ?: return null
    return seenLengthOf(handle, Seen(view.camera, width, height), with(density) { FACE_ARROW.toPx() })
}
