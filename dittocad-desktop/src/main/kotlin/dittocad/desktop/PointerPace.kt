package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.ui.PointerFraction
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
 */
internal class PointerPace(private val frameNanos: Long) : EventQueue() {
    private var heldMove: MouseEvent? = null
    private var heldWheel: MouseWheelEvent? = null
    private val cursor = SystemCursor()

    // When what is kept may next be handed on: a frame after the last time it was due, so a late hand-on never puts the
    // next one later; or a frame on from now, after the pointer rested.
    private var nextDue = Long.MIN_VALUE / 2
    private var waiting = false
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

    override fun dispatchEvent(event: AWTEvent) {
        when {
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
        when {
            // After the pointer rested a frame or more, its first move goes at once.
            !waiting && now - nextDue >= frameNanos -> handDue(now)
            // While it moves, on the frames' grid, the same way whatever its rate.
            !waiting -> {
                waiting = true
                val wait = (nextDue - now).coerceAtLeast(0L)
                timer.schedule({ EventQueue.invokeLater { handDue(System.nanoTime()) } }, wait, TimeUnit.NANOSECONDS)
            }
        }
    }

    /** Hands on what is kept as it falls due at [now]. */
    private fun handDue(now: Long) {
        waiting = false
        if (heldMove == null && heldWheel == null) return
        nextDue = if (now - nextDue >= frameNanos) now + frameNanos else nextDue + frameNanos
        handKept()
    }

    /** Hands on what is kept, the move before the wheel, as they came. */
    private fun handKept() {
        val move = heldMove
        val wheel = heldWheel
        heldMove = null
        heldWheel = null
        if (move == null && wheel == null) return
        handed++
        move?.let {
            // What the system's cursor says of where the pointer is, to the part of a point the event rounded away: read
            // here, once for each move handed on, at most once a frame.
            PointerFraction.now = cursor.fractionOf(it)
            PointerFraction.handing = true
            try {
                super.dispatchEvent(it)
            } finally {
                PointerFraction.now = Offset.Zero
                PointerFraction.handing = false
            }
        }
        wheel?.let { super.dispatchEvent(it) }
    }

    companion object {
        /**
         * Puts a pace on the window's pointer events from here on, at a frame of the fastest screen (60 a second where
         * none says); the pace put.
         */
        fun install(): PointerPace = PointerPace(NANOS_PER_SECOND / fastestScreen()).also {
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

private const val NANOS_PER_SECOND = 1_000_000_000L
private const val DEFAULT_RATE = 60
