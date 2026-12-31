package dittocad.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.pinches
import com.isycat.compose.ditto.touchpadZoom
import com.isycat.compose.ui.wheelNotches
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * The one place the interface reads the pointer's events (docs/ux-standards.md, the pointer's rate). Everything else
 * is handed [PointerStep]s: a press, a release, the pointer coming in or going out, each as it comes; and, through
 * [pointerSteps] alone, the moves and wheel turns of a frame merged into one step, handed at most once a frame,
 * however often the mouse reports. Code outside this file and PerFrame.kt never reads a pointer event itself
 * (PointerInputRuleTest), so no piece of the interface can do work for each of a mouse's reports.
 */
enum class StepKind {
    PRESS,
    RELEASE,
    MOVE,
    SCROLL,
    ENTER,
    EXIT,
    HELD_STILL,

    /** The press under way first moved past its [PointerSteps.dragSlop]: once a press, as it happens, before the move is merged. */
    DRAGGED,
}

/** How far the pointer [moved] and the wheel turned ([scrolled], in [notches]) over a step. */
internal class Travel(val moved: Offset = Offset.Zero, val scrolled: Offset = Offset.Zero, val notches: Float = 0f)

/**
 * One step of the pointer: what it is, where the pointer is, how far it [moved] and how far the wheel turned
 * ([scrolled], in [notches]) since the step before of its kind, with the buttons and keys held, as its [last] event says. A press, a release, coming in or going out, or a drag told apart is one event, which [consume] takes for this
 * handler alone ([own]); [consumed] says whether another took it first, and a merged step was where its last event was.
 */
@OptIn(ExperimentalComposeUiApi::class)
class PointerStep internal constructor(
    val kind: StepKind,
    private val last: PointerEvent,
    private val travel: Travel,
    val consumed: Boolean,
    private val own: Boolean,
    val uptimeMillis: Long = last.changes.first().uptimeMillis,
) {
    val position: Offset get() = last.changes.first().position
    val moved: Offset get() = travel.moved
    val scrolled: Offset get() = travel.scrolled
    val notches: Float get() = travel.notches
    val buttons: PointerButtons get() = last.buttons
    val button: PointerButton? get() = last.button
    val keyboardModifiers: PointerKeyboardModifiers get() = last.keyboardModifiers
    val pressed: Boolean get() = last.changes.first().pressed
    val type: PointerType get() = last.changes.first().type

    /** Takes a press, release, coming in or going out for this handler alone; a merged step's events are taken already. */
    fun consume() {
        if (own) last.changes.forEach { it.consume() }
    }
}

/**
 * What a handler of [PointerStep]s may ask of where it is: its size, the pointer's configuration, the density, and to
 * [claim] the press under way, so every move and the release of it are taken from what is under or around this, as
 * they come, until it is let go.
 */
class PointerSteps internal constructor(private val scope: PointerInputScope) : Density by scope {
    internal var claimed = false

    /**
     * Whether the pointer's moves are this one's while it is not pressed, as a handle's are while the pointer is over
     * it: each is taken from what is under it as it comes, so nothing there looks under the pointer meanwhile.
     */
    var takesMoves = false

    val size: IntSize get() = scope.size
    val viewConfiguration: ViewConfiguration get() = scope.viewConfiguration

    /**
     * How far a press of a pointer of [type] goes before it is a drag, not a click: a mouse's or a pen's few pixels, as
     * a desktop's own drag threshold, never a touch screen's slop, which held back every turn of the view by a
     * fingertip's width; a finger keeps its touch slop.
     */
    fun dragSlop(type: PointerType): Float =
        if (type == PointerType.Touch) viewConfiguration.touchSlop else minOf(viewConfiguration.touchSlop, DRAG_SLOP.toPx())

    /** Takes every move and the release of the press under way from everything else, until it is let go. */
    fun claim() {
        claimed = true
    }
}

/** A mouse's or a pen's drag threshold, as a desktop's own: a few pixels. */
internal val DRAG_SLOP = 3.dp

/** A tap here, a press let go without dragging, as [tapped]; a press elsewhere goes on as it would. */
fun Modifier.taps(key: Any?, tapped: () -> Unit): Modifier = pointerInput(key) { detectTapGestures { tapped() } }

/**
 * Presses, releases, the pointer coming in and going out, a press first dragged past the touch slop
 * ([StepKind.DRAGGED]), and, where [holdMillis] says how long after a press it counts as held, a
 * [StepKind.HELD_STILL] once it has been held that long without a release, once a press; never a move or a wheel turn.
 * For what needs nothing as the pointer goes.
 */
fun Modifier.pointerPresses(
    key: Any?,
    pass: PointerEventPass = PointerEventPass.Main,
    holdMillis: (PointerSteps.() -> Long?)? = null,
    handle: PointerSteps.(PointerStep) -> Unit,
): Modifier = pointerInput(key) { stepsOf(this, pass, StepReader(PointerSteps(this), null, false, { holdMillis?.invoke(this) }, handle)) }

/**
 * Every step of the pointer, its moves and wheel turns merged a frame at a time and handed at most once a frame, just
 * before it is drawn; a press, release, coming in or going out hands what was merged first, so nothing is reordered.
 * Where [claimsWheel], each wheel turn is taken from what is around this as it comes.
 */
@Composable
fun Modifier.pointerSteps(
    key: Any?,
    pass: PointerEventPass = PointerEventPass.Main,
    claimsWheel: Boolean = false,
    holdMillis: (PointerSteps.() -> Long?)? = null,
    handle: PointerSteps.(PointerStep) -> Unit,
): Modifier {
    val perFrame = remember { PerFrame() }
    FlushEachFrame(perFrame)
    val handles by rememberUpdatedState(handle)
    val wheel by rememberUpdatedState(claimsWheel)
    val hold by rememberUpdatedState(holdMillis)
    return pointerInput(key) {
        stepsOf(this, pass, StepReader(PointerSteps(this), perFrame, wheel, { hold?.invoke(this) }) { handles(it) })
    }
}

/**
 * A frame's pinch of the view: what it shows goes along by [moved], then becomes [zoom] times as large about [at]. Of
 * two [fingers] on a touch screen, whose middle is now at [at], or else of a touchpad, with the pointer there.
 */
class PinchStep internal constructor(val at: Offset, val moved: Offset, val zoom: Float, val fingers: Boolean)

/**
 * Pinches of this view and of all in it, merged a frame at a time and handed to [pinched] at most once a frame. A second
 * finger down has [givesWay] end what the first began; from then until the last has left, when [over] is called, every
 * step below comes consumed. A touchpad's pinch has neither. It goes before the view's own steps in the chain.
 */
@Composable
fun Modifier.pinchSteps(givesWay: () -> Unit, over: () -> Unit, pinched: (PinchStep) -> Unit): Modifier {
    val perFrame = remember { PerFrame() }
    FlushEachFrame(perFrame)
    val merged = remember { MergedPinch() }
    val handles by rememberUpdatedState(pinched)
    val frame = remember { { merged.take()?.let { handles(it) } ?: Unit } }
    return pinches(
        onStart = {
            perFrame.flush()
            merged.fingers = true
            givesWay()
        },
        onEnd = {
            perFrame.flush()
            merged.fingers = false
            over()
        },
    ) {
        merged.add(it.at, it.moved, it.zoom)
        perFrame.offer(frame)
    }
}

/** The pinches of a frame as one: how far they moved added up, how far they zoomed multiplied, about where the last was. */
private class MergedPinch {
    var fingers = false
    private var at: Offset? = null
    private var moved = Offset.Zero
    private var zoom = 1f

    fun add(at: Offset, moved: Offset, zoom: Float) {
        this.at = at
        this.moved += moved
        this.zoom *= zoom
    }

    fun take(): PinchStep? = at?.let { PinchStep(it, moved, zoom, fingers) }.also {
        at = null
        moved = Offset.Zero
        zoom = 1f
    }
}

private suspend fun stepsOf(scope: PointerInputScope, pass: PointerEventPass, reader: StepReader) {
    scope.awaitPointerEventScope {
        while (true) {
            val wait = reader.waitFor()
            val event = next(pass, wait)
            if (event == null) reader.heldStill(checkNotNull(wait)) else reader.read(event)
        }
    }
}

/**
 * Reads the pointer's events into steps for [steps]' handler: the moves and wheel turns of a frame kept in [perFrame]
 * (none where null: presses alone), all else handed as it comes, what was kept handed first.
 */
private class StepReader(
    private val steps: PointerSteps,
    private val perFrame: PerFrame?,
    private val claimsWheel: Boolean,
    private val holdMillis: PointerSteps.() -> Long?,
    private val handle: PointerSteps.(PointerStep) -> Unit,
) {
    private val merged = Merged()

    // Made once, so an event keeps the frame's work without making anything.
    private val frame = {
        merged.takeMove()?.let { steps.handle(it) }
        merged.takeScroll()?.let { steps.handle(it) }
        Unit
    }
    private var pressed = false
    private var pressedAt = 0L
    private var pressedWhere = Offset.Zero
    private var heldStill = false
    private var dragged = false
    private var lastAt = 0L
    private var lastPosition: Offset? = null
    private var lastButtons = PointerButtons()
    private var lastModifiers = PointerKeyboardModifiers()

    /**
     * How long to wait for the next event before the press under way counts as held still; null to wait for it. A press
     * dragged past the touch slop is never held still: told apart here, as its events come, not by its handler, which
     * learns of the drag only in the frame that hands its moves on (on a slow machine, after the hold had passed).
     */
    fun waitFor(): Long? {
        if (!pressed || heldStill || dragged) return null
        return steps.holdMillis()?.let { (pressedAt + it - lastAt).coerceAtLeast(1L) }
    }

    fun heldStill(waited: Long) {
        lastAt += waited
        heldStill = true
        perFrame?.flush()
        steps.handle(merged.still(lastAt))
    }

    fun read(event: PointerEvent) {
        val change = event.changes.first()
        lastAt = change.uptimeMillis
        val sameMove = event.type == PointerEventType.Move && unchangedMove(event)
        if (event.type == PointerEventType.Exit) {
            lastPosition = null
        } else {
            lastPosition = change.position
            lastButtons = event.buttons
            lastModifiers = event.keyboardModifiers
        }
        if (sameMove) {
            if (steps.claimed || steps.takesMoves) event.changes.forEach { it.consume() }
            return
        }
        if (event.type == PointerEventType.Move) draggedPast(event)
        when (event.type) {
            PointerEventType.Move -> kept(event, steps.claimed || steps.takesMoves, wheel = false)
            // A touchpad's pinch comes as a turn of the wheel too: it is [pinchSteps]' alone.
            PointerEventType.Scroll -> if (event.touchpadZoom() == 1f) kept(event, claimsWheel, wheel = true)
            PointerEventType.Enter, PointerEventType.Exit -> crossed(event)
            else -> now(event)
        }
    }

    // Compose sends synthetic zero-delta moves on layout updates; forwarding them causes feedback loops.
    private fun unchangedMove(event: PointerEvent): Boolean {
        val change = event.changes.first()
        val samePlace = change.position == lastPosition && change.position == change.previousPosition
        return samePlace && event.buttons == lastButtons && event.keyboardModifiers == lastModifiers
    }

    /** Keeps a move or wheel turn for the frame, merged into its kind's step, taken from what is around this where [takes]. */
    private fun kept(event: PointerEvent, takes: Boolean, wheel: Boolean) {
        val each = perFrame ?: return
        // Merged before it is taken, so the step says whether another took it first.
        if (wheel) merged.scroll(event) else merged.move(event)
        if (takes) event.changes.forEach { it.consume() }
        each.offer(frame)
    }

    /**
     * The pointer coming in or going out, which moves it too: a move that crosses the edge comes as this, not as a move.
     * How far it went is merged with the frame's move and handed before it, so a drag carried out past the edge follows.
     */
    private fun crossed(event: PointerEvent) {
        val change = event.changes.first()
        if (perFrame != null && change.position != change.previousPosition) {
            draggedPast(event)
            kept(event, steps.claimed || steps.takesMoves, wheel = false)
        }
        now(event)
    }

    /** Hands a press first moved past the touch slop on at once, once a press. */
    private fun draggedPast(event: PointerEvent) {
        if (!pressed || dragged) return
        val change = event.changes.first()
        if ((change.position - pressedWhere).getDistance() <= steps.dragSlop(change.type)) return
        dragged = true
        perFrame?.flush()
        steps.handle(merged.now(StepKind.DRAGGED, event))
    }

    private fun now(event: PointerEvent) {
        perFrame?.flush()
        val kind = KINDS[event.type] ?: return
        if (steps.claimed && (kind == StepKind.PRESS || kind == StepKind.RELEASE)) event.changes.forEach { it.consume() }
        steps.handle(merged.now(kind, event))
        val change = event.changes.first()
        if (kind == StepKind.PRESS) {
            pressed = true
            pressedAt = lastAt
            pressedWhere = change.position
            heldStill = false
            dragged = false
        }
        if (kind == StepKind.RELEASE && !change.pressed) {
            pressed = false
            steps.claimed = false
        }
    }

    private companion object {
        val KINDS = mapOf(
            PointerEventType.Press to StepKind.PRESS,
            PointerEventType.Release to StepKind.RELEASE,
            PointerEventType.Enter to StepKind.ENTER,
            PointerEventType.Exit to StepKind.EXIT,
        )
    }
}

/** The pointer's next event, or null where it was held still for [wait] milliseconds without one. */
private suspend fun AwaitPointerEventScope.next(pass: PointerEventPass, wait: Long?): PointerEvent? =
    if (wait == null) awaitPointerEvent(pass) else withTimeoutOrNull(wait) { awaitPointerEvent(pass) }

/** The moves and wheel turns of a frame, each kind merged into one step; and where the pointer last was. */
private class Merged {
    private var last: PointerEvent? = null
    private var moved = Offset.Zero
    private var moving: PointerEvent? = null
    private var scrolled = Offset.Zero
    private var notches = 0f
    private var scrolling: PointerEvent? = null
    private var consumed = false

    fun move(event: PointerEvent) {
        val change = event.changes.first()
        moved += change.position - change.previousPosition
        consumed = change.isConsumed
        moving = event
        last = event
    }

    fun scroll(event: PointerEvent) {
        scrolled += event.changes.first().scrollDelta
        notches += event.wheelNotches()
        scrolling = event
        last = event
    }

    fun takeMove(): PointerStep? {
        val event = moving ?: return null
        return PointerStep(StepKind.MOVE, event, Travel(moved = moved), consumed, own = false).also {
            moving = null
            moved = Offset.Zero
        }
    }

    fun takeScroll(): PointerStep? {
        val event = scrolling ?: return null
        val travel = Travel(scrolled = scrolled, notches = notches)
        return PointerStep(StepKind.SCROLL, event, travel, event.changes.first().isConsumed, own = false).also {
            scrolling = null
            scrolled = Offset.Zero
            notches = 0f
        }
    }

    fun now(kind: StepKind, event: PointerEvent): PointerStep {
        val change = event.changes.first()
        last = event
        // A drag told apart is a move merged too: how far it went is the merged move's, never counted twice.
        // So is a move that came as the pointer coming in or going out.
        val moved = if (kind in TRAVELLED) Offset.Zero else change.position - change.previousPosition
        return PointerStep(kind, event, Travel(moved = moved), change.isConsumed, own = true)
    }

    private companion object {
        val TRAVELLED = setOf(StepKind.DRAGGED, StepKind.ENTER, StepKind.EXIT)
    }

    fun still(at: Long): PointerStep = PointerStep(StepKind.HELD_STILL, checkNotNull(last), Travel(), consumed = false, own = false, at)
}

/**
 * Whether this drag, pressed at [from], is one that slides a value: the first button's, and a finger's only sideways, as
 * a finger going up or down scrolls the panel.
 */
internal fun PointerStep.slides(from: Offset): Boolean {
    if (type != PointerType.Touch) return buttons.isPrimaryPressed
    val gone = position - from
    return abs(gone.x) > abs(gone.y)
}
