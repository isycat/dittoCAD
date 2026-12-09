package dittocad.desktop

import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.channels.Channel
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The mouse's polling rate costs nothing (owner, 2026-11-12 and 2026-11-19): the window's pointer moves and wheel turns
 * reach the interface at most once a frame of the fastest screen, whatever rate the mouse reports at. A move only keeps
 * where the pointer is, the latest winning; a wheel's turns add up; what is kept is handed on a frame after the last
 * handed on, and at once before any other pointer event, a press or a release, so nothing is reordered or lost. A
 * mouse at 4000 Hz costs the window's thread what one at the screen's own rate does.
 *
 * What is kept is handed on as each frame is drawn ([handOnFrames]), so each frame turns the view by all the pointer
 * went since the frame before, and by nothing it has not: a timer of its own, at the screen's rate but not in step with
 * the frames drawn, beat against them, so one frame took two moves and the next none, and a steady drag turned the view
 * in uneven steps (owner, 2026-11-26). The timer is kept only for a window that draws no frames, two frames late.
 */
internal class PointerPace(
    private val frameNanos: Long,
    private val post: (Runnable) -> Unit = EventQueue::invokeLater,
    /** Told of each event the window's thread has run, after it: what a check of the window waits on. */
    private val dispatched: (AWTEvent) -> Unit = {},
) : EventQueue() {
    private var heldMove: MouseEvent? = null
    private var heldWheel: MouseWheelEvent? = null
    private val handing = HandOn(frameNanos)

    // Told when a move or a wheel turn is kept, for the next frame drawn to hand it on.
    private val kept = Channel<Unit>(Channel.CONFLATED)
    private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { run ->
        Thread(run, "pointer pace").apply { isDaemon = true }
    }

    /** How many pointer moves and wheel turns came, and how many times they were handed on: what the checks count. */
    @Volatile var came = 0L
        private set

    @Volatile var handed = 0L
        private set

    /** The frames a second the pointer's events are handed on at most: the fastest screen's. */
    val perSecond: Long get() = NANOS_PER_SECOND / frameNanos

    /** Whether a pointer move or a wheel turn is kept, not yet handed on. Read on the window's thread. */
    val holding: Boolean get() = heldMove != null || heldWheel != null

    public override fun dispatchEvent(event: AWTEvent) {
        try {
            paced(event)
        } finally {
            dispatched(event)
        }
    }

    private fun paced(event: AWTEvent) {
        when {
            // A turn nothing hears, as Windows hands the window round the interface one it already had: on as it came.
            event is MouseWheelEvent && !heard(event) -> super.dispatchEvent(event)
            event is MouseWheelEvent -> keep(event)
            event is MouseEvent && (event.id == MouseEvent.MOUSE_MOVED || event.id == MouseEvent.MOUSE_DRAGGED) -> keep(event)
            event is MouseEvent -> {
                // A press, a release, coming in or going out: what came before it first, as it came.
                handKept()
                super.dispatchEvent(event)
            }
            else -> super.dispatchEvent(event)
        }
    }

    private fun keep(event: MouseEvent) {
        came++
        // A different window's, or a wheel turned with other keys held, is handed on before what comes after it.
        if (event is MouseWheelEvent) {
            if (heldMove != null) handKept()
            val adding = heldWheel?.takeIf { it.source === event.source && it.modifiersEx == event.modifiersEx }
            if (adding == null) handKept()
            heldWheel = adding?.let { added(it, event) } ?: event
        } else {
            if (heldWheel != null || heldMove?.let { it.source !== event.source || it.id != event.id } == true) handKept()
            heldMove = event
        }
        val now = System.nanoTime()
        when (handing.kept(now, TimeUnit.MILLISECONDS.toNanos(event.`when`))) {
            HandOn.At.NOW -> handKept().also { handing.handed(now) }
            HandOn.At.FRAME -> {
                kept.trySend(Unit)
                // For a window that draws no frame: handed on two frames late, as a frame would have.
                timer.schedule({ post { handLate(System.nanoTime()) } }, 2 * frameNanos, TimeUnit.NANOSECONDS)
            }
            HandOn.At.WAITING -> Unit
        }
    }

    /**
     * Hands on what is kept as each frame of the window is drawn, from the frame's own clock: called from the window's
     * composition, it runs as long as the window does. The events go as a task of the window's thread of their own,
     * [post]ed, never from inside this coroutine: handed on here, they re-enter the interface's dispatcher while it runs
     * its tasks, which breaks its task list and the coroutines in it.
     */
    suspend fun handOnFrames() {
        while (true) {
            kept.receive()
            withFrameNanos { handing.drawn() }
            post { handFrame(System.nanoTime()) }
        }
    }

    private fun handFrame(now: Long) {
        if (handing.frame()) handKept().also { handing.handed(now) }
    }

    private fun handLate(now: Long) {
        if (handing.late(now)) handKept().also { handing.handed(now) }
    }

    /** Whether anything hears [event]'s turn: its component, or one round it, listens for the wheel. */
    private fun heard(event: MouseWheelEvent): Boolean =
        generateSequence(event.component) { it.parent }.any { it.mouseWheelListeners.isNotEmpty() }

    /** Hands on what is kept, the move before the wheel, as they came. */
    private fun handKept() {
        val move = heldMove
        val wheel = heldWheel
        heldMove = null
        heldWheel = null
        if (move == null && wheel == null) return
        handed++
        move?.let { super.dispatchEvent(it) }
        wheel?.let { super.dispatchEvent(it) }
    }

    companion object {
        /**
         * Puts a pace on the window's pointer events from here on, at a frame of the fastest screen (60 a second where
         * none says), [dispatched] told of each event run; the pace put.
         */
        fun install(dispatched: (AWTEvent) -> Unit = {}): PointerPace =
            PointerPace(NANOS_PER_SECOND / fastestScreen(), dispatched = dispatched).also {
                Toolkit.getDefaultToolkit().systemEventQueue.push(it)
                installed = it
            }

        /** The pace put, once it is: what a check counts. */
        @Volatile
        var installed: PointerPace? = null
            private set

        private fun fastestScreen(): Int = runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.maxOf { it.displayMode.refreshRate }
        }.getOrNull()?.takeIf { it > 0 } ?: DEFAULT_RATE
    }
}

/** [first]'s turns with [then]'s added, where the pointer is at [then]. */
private fun added(first: MouseWheelEvent, then: MouseWheelEvent) = MouseWheelEvent(
    then.component,
    then.id,
    then.`when`,
    then.modifiersEx,
    then.x,
    then.y,
    then.xOnScreen,
    then.yOnScreen,
    then.clickCount,
    then.isPopupTrigger,
    then.scrollType,
    then.scrollAmount,
    first.wheelRotation + then.wheelRotation,
    first.preciseWheelRotation + then.preciseWheelRotation,
)

/**
 * When a pointer move kept is handed on: at once after the pointer rested a frame or more, else with the next frame
 * drawn; a window that draws none hands it on two frames late. The pointer rests where both the times its events were
 * made and the times they reached the window's thread are a frame apart. Judged by when the thread came free alone, a
 * thread behind a flood of events comes free between frames, and handing on then gave smoke-model's portable check 794
 * hand-ons in 359 frames (2026-11-30). Judged by when the events were made alone, their clock counts whole ticks of the
 * system's, about 16 ms on Windows, so each tick looked like a rest in the middle of a steady drag and handed on between
 * frames (the exe's window check, 899 hand-ons against a limit of 724, 2026-12-09). The window's thread alone asks it.
 */
internal class HandOn(private val frameNanos: Long) {
    enum class At { NOW, FRAME, WAITING }

    private var last = Long.MIN_VALUE / 2
    private var lastCame = Long.MIN_VALUE / 2
    private var lastKept = Long.MIN_VALUE / 2
    private var waiting = false
    private var drawn = 0L
    private var drawnWhenKept = 0L

    /**
     * A move or a wheel turn made at [came] kept at [now]: whether it goes at once, waits for the next frame, or waits
     * already.
     */
    fun kept(now: Long, came: Long): At {
        val rested = came - lastCame >= frameNanos && now - lastKept >= frameNanos
        lastCame = came
        lastKept = now
        return when {
            waiting -> At.WAITING
            rested && now - last >= frameNanos -> At.NOW
            else -> At.FRAME.also {
                waiting = true
                drawnWhenKept = drawn
            }
        }
    }

    /** A frame was drawn for what is kept: it goes with that frame, never with the timer. */
    fun drawn() {
        drawn++
    }

    /** A frame is drawn: whether what is kept goes now. */
    fun frame(): Boolean = waiting

    /** The timer for a window that draws no frame came at [now]: whether what is kept goes now. */
    fun late(now: Long): Boolean = waiting && drawn == drawnWhenKept && now - last >= 2 * frameNanos

    /** What was kept went at [now]. */
    fun handed(now: Long) {
        waiting = false
        last = now
    }
}

private const val NANOS_PER_SECOND = 1_000_000_000L
private const val DEFAULT_RATE = 60
