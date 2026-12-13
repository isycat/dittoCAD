package dittocad.desktop

import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.channels.Channel
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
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
 * in uneven steps (owner, 2026-11-26). How many go is [HandOn]'s one gate: once for each frame drawn.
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

    /** How many pointer moves and wheel turns came, and how many times they were handed on: what the checks count. */
    @Volatile var came = 0L
        private set

    @Volatile var handed = 0L
        private set

    /** How many times what was kept was handed on, by why: what a check names when it is handed on too often. */
    val handedBy: MutableMap<String, Long> = java.util.concurrent.ConcurrentHashMap()

    /** How many frames the window drew for what was kept. */
    @Volatile var framesForKept = 0L
        private set

    /** The frames a second the pointer's events are handed on at most: the fastest screen's. */
    val perSecond: Long get() = NANOS_PER_SECOND / frameNanos

    /** Whether a pointer move or a wheel turn is kept, not yet handed on. Read on the window's thread. */
    val holding: Boolean get() = heldMove != null || heldWheel != null

    /** How deep dispatches run in one another, as a modal loop runs one inside another's. */
    private var depth = 0

    public override fun dispatchEvent(event: AWTEvent) {
        val began = System.nanoTime()
        depth++
        try {
            paced(event)
        } finally {
            dispatched(event)
            // Dispatches inside another, as a modal loop runs them, are timed by the outermost alone.
            if (--depth == 0) WindowWork.worked(System.nanoTime() - began)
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
                handKept("before a press or release")
                super.dispatchEvent(event)
            }
            else -> super.dispatchEvent(event)
        }
    }

    private fun keep(event: MouseEvent) {
        came++
        // A different window's, or a wheel turned with other keys held, is handed on before what comes after it.
        if (event is MouseWheelEvent) {
            if (heldMove != null) handKept("a move before a wheel turn")
            val adding = heldWheel?.takeIf { it.source === event.source && it.modifiersEx == event.modifiersEx }
            if (adding == null) handKept("a wheel turn of another kind")
            heldWheel = adding?.let { added(it, event) } ?: event
        } else {
            if (heldWheel != null ||
                heldMove?.let { it.source !== event.source || it.id != event.id } == true
            ) {
                handKept("a move of another kind")
            }
            heldMove = event
        }
        val now = System.nanoTime()
        when (handing.kept(now, TimeUnit.MILLISECONDS.toNanos(event.`when`))) {
            HandOn.At.NOW -> handKept("at once, after a rest")
            HandOn.At.FRAME -> kept.trySend(Unit)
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
        try {
            while (true) {
                kept.receive()
                withFrameNanos {
                    handing.drawn(System.nanoTime())
                    framesForKept++
                }
                post { handFrame() }
            }
        } finally {
            // Gone with its window, perhaps holding a frame asked for: asked again, for any window drawing after it.
            kept.trySend(Unit)
        }
    }

    private fun handFrame() {
        when {
            handing.frame() -> handKept(WITH_FRAME)
            // This frame gave back a press's hand-on spent ahead: what is kept goes with the next, asked for here; and
            // the frames give back all a press spent ahead while the pointer rests, so the move after the rest goes at once.
            handing.waiting || !handing.given -> kept.trySend(Unit)
        }
    }

    /** Whether anything hears [event]'s turn: its component, or one round it, listens for the wheel. */
    private fun heard(event: MouseWheelEvent): Boolean =
        generateSequence(event.component) { it.parent }.any { it.mouseWheelListeners.isNotEmpty() }

    /** Hands on what is kept, the move before the wheel, as they came: the one way anything kept goes, spending a hand-on. */
    private fun handKept(why: String) {
        val move = heldMove
        val wheel = heldWheel
        heldMove = null
        heldWheel = null
        if (move == null && wheel == null) return
        handing.spent()
        // The frame drawn next gives back the hand-on spent here.
        kept.trySend(Unit)
        handed++
        handedBy.merge(why, 1L, Long::plus)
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
 * When a pointer move kept is handed on, and the one gate every hand-on passes: the window hands the pointer on once a
 * frame it draws, by construction. Each frame drawn for what is kept gives one hand-on ([drawn]), never more than one
 * saved up; every hand-on, whatever sends it, spends one ([spent]). A frame's hand-on and one at once after a rest go
 * only with one to spend. A press, a release or an event of another kind is never held back: what is kept goes before
 * it whatever is left, spending ahead, one at most, and the frames after it give back what it spent before anything
 * else goes. So over any stretch the window hands on at most once for each frame it drew, one more, and what a press
 * spent ahead. Patching each way of handing on apart (at once after a rest, before a press, a timer for a window drawing none)
 * left one of them always free to go on top of a frame's own on a heavy model's long, uneven frames (Support Wabeco's
 * window check, 186 hand-ons in 179 frames drawn, 2026-12-10).
 *
 * The pointer rests where both the times its events were made and the times they reached the window's thread are a
 * frame apart, the window's own frame, the longest of its last few drawn, never the screen's alone: the events' clock
 * counts whole ticks of the system's, about 16 ms on Windows, and a thread busy between two events of a flood comes
 * free between frames, and either alone looked like a rest in the middle of a steady drag. The window's thread alone
 * asks it.
 */
internal class HandOn(private val frameNanos: Long) {
    enum class At { NOW, FRAME, WAITING }

    private var lastCame = Long.MIN_VALUE / 2
    private var lastKept = Long.MIN_VALUE / 2
    private var held = false

    // Hand-ons the frames drawn have given and none has spent: one at most, one below none at most where a press spent
    // ahead.
    private var allowance = 1
    private var drawn = 0L
    private var lastDrawn = Long.MIN_VALUE / 2
    private val apart = LongArray(FRAMES_WEIGHED)

    /**
     * A move or a wheel turn made at [came] kept at [now]: whether it goes at once, waits for the next frame, or waits
     * already.
     */
    fun kept(now: Long, came: Long): At {
        val rested = came - lastCame >= frameNanos && now - lastKept >= windowFrame()
        lastCame = came
        lastKept = now
        return when {
            held -> At.WAITING
            rested && allowance > 0 -> At.NOW
            else -> At.FRAME.also { held = true }
        }
    }

    /** A frame was drawn at [now] for what is kept: it gives one hand-on. */
    fun drawn(now: Long) {
        if (drawn > 0) apart[(drawn % FRAMES_WEIGHED).toInt()] = now - lastDrawn
        lastDrawn = now
        drawn++
        allowance = minOf(1, allowance + 1)
    }

    /** After a frame drawn: whether what is kept goes now, a hand-on given and not spent. */
    fun frame(): Boolean = held && allowance > 0

    /** Whether something kept waits to go. */
    val waiting: Boolean get() = held

    /** Whether a hand-on is given and not spent: what the frames drawn give back. */
    val given: Boolean get() = allowance > 0

    /**
     * What was kept went, whatever sent it: one hand-on spent, ahead where none was left. Never more than one ahead: a
     * wheel turned while the pointer moves sends each ahead of the other, and spent ahead without end, the moves after
     * it would wait a frame for each.
     */
    fun spent() {
        allowance = maxOf(allowance - 1, -1)
        held = false
    }

    /** The window's frame: the longest of its last few drawn, the screen's at least. */
    private fun windowFrame(): Long = maxOf(frameNanos, apart.max())
}

private const val NANOS_PER_SECOND = 1_000_000_000L

/** Why what was kept went: with a frame drawn for it. */
private const val WITH_FRAME = "with a frame"

/** How many of the window's last frames a rest is weighed by. */
private const val FRAMES_WEIGHED = 8
private const val DEFAULT_RATE = 60
