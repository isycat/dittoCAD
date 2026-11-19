package dittocad.desktop

import dittocad.ui.Session
import dittocad.ui.pointerWork
import org.jetbrains.skiko.SkiaLayer
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent

/**
 * The mouse's polling rate costs nothing, in the real window: the same motion over the model, hovering, panning with the
 * right button and zooming with the wheel, made once with [BASE_RATE] events a second and once with [FASTER] times as
 * many, does no more work: looks under the pointer, view steps, camera changes, compositions and model draws, each
 * within a frame or two of the slower's, or at most once a frame of the screen over the seconds it acts in ([ONCE_A_FRAME]):
 * the slower mouse may land a little under the screen's rate, never the faster over it. Each event is posted to the window's queue as it comes, as the system
 * posts a mouse's, through the [pace] the app puts on them. Null where it holds; else what grew with the rate.
 */
internal fun pointerRateCheck(layer: SkiaLayer, session: Session, middle: Pair<Int, Int>, pace: PointerPace): String? {
    val camera = onWindow { session.view.camera }
    // Once first, uncounted, so neither is the first the app makes cold.
    motion(layer, session, middle, BASE_RATE, pace)
    val slow = motion(layer, session, middle, BASE_RATE, pace)
    val fast = motion(layer, session, middle, BASE_RATE * FASTER, pace)
    // The view as it was, for the steps after.
    onWindow { session.view.camera = camera }
    println("Window check: pointer rate, $BASE_RATE Hz: ${slow.work}, ${slow.handed} of ${slow.came} pointer events handed on")
    println("Window check: pointer rate, ${BASE_RATE * FASTER} Hz: ${fast.work}, ${fast.handed} of ${fast.came} pointer events handed on")
    val grew = fast.work.filter { (kind, count) ->
        val framed = ONCE_A_FRAME[kind]?.let { seconds -> seconds * pace.perSecond + FRAMES_SLACK }
        count > (slow.work[kind] ?: 0L) * SLACK + FRAMES_SLACK && (framed == null || count > framed)
    }
    return grew.takeIf { it.isNotEmpty() }?.let { more ->
        "with $FASTER times the pointer events the same motion did more work: " +
            more.entries.joinToString { (kind, count) -> "$kind ${slow.work[kind]} → $count" }
    }
}

private class Motion(val work: Map<String, Long>, val came: Long, val handed: Long)

/** The motion, [rate] events a second: what work it did, and how many pointer events [pace] handed on of those that came. */
private fun motion(layer: SkiaLayer, session: Session, middle: Pair<Int, Int>, rate: Int, pace: PointerPace): Motion {
    val before = onWindow { session.pointerWork() }
    val (came, handed) = pace.came to pace.handed
    val queue = Toolkit.getDefaultToolkit().systemEventQueue
    fun send(event: MouseEvent) = queue.postEvent(event)
    val (x0, y0) = middle
    val target = layer.canvas
    fun mouse(id: Int, x: Int, y: Int, modifiers: Int, button: Int) =
        MouseEvent(target, id, System.currentTimeMillis(), modifiers, x, y, 1, false, button)
    // Hovering across the model, then panning back across it with the right button held, each over a second.
    sweep(rate) { f -> send(mouse(MouseEvent.MOUSE_MOVED, x0 - SWEEP + (2 * SWEEP * f).toInt(), y0, 0, MouseEvent.NOBUTTON)) }
    send(mouse(MouseEvent.MOUSE_PRESSED, x0 + SWEEP, y0, InputEvent.BUTTON3_DOWN_MASK, MouseEvent.BUTTON3))
    sweep(rate) { f ->
        send(
            mouse(
                MouseEvent.MOUSE_DRAGGED,
                x0 + SWEEP - (2 * SWEEP * f).toInt(),
                y0 + (SWEEP * f / 2).toInt(),
                InputEvent.BUTTON3_DOWN_MASK,
                MouseEvent.NOBUTTON,
            ),
        )
    }
    send(mouse(MouseEvent.MOUSE_RELEASED, x0 - SWEEP, y0 + SWEEP / 2, 0, MouseEvent.BUTTON3))
    // The wheel, as many notches in and then out whatever the rate, a fast wheel reporting each in fractions.
    val turns = rate
    sweep(turns) { f ->
        val rotation = (if (f < 0.5) -NOTCHES else NOTCHES) * 2.0 / turns
        send(
            MouseWheelEvent(
                target, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), 0, x0, y0, x0, y0, 0, false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 0, rotation,
            ),
        )
    }
    // Every frame asked for drawn before counting.
    Thread.sleep(SETTLE_MILLIS)
    val after = onWindow { session.pointerWork() }
    return Motion(after.mapValues { (kind, count) -> count - (before[kind] ?: 0L) }, pace.came - came, pace.handed - handed)
}

/** Calls [step] [rate] times evenly over a second, with how far through it is, from 0 to 1. */
private fun sweep(rate: Int, step: (Double) -> Unit) {
    val start = System.nanoTime()
    repeat(rate) { i ->
        val due = start + i * NANOS_PER_SECOND / rate
        while (System.nanoTime() < due) Thread.onSpinWait()
        step(i.toDouble() / rate)
    }
}

private fun <T> onWindow(action: () -> T): T {
    var result: T? = null
    EventQueue.invokeAndWait { result = action() }
    @Suppress("UNCHECKED_CAST")
    return result as T
}

private const val BASE_RATE = 500
private const val FASTER = 8
private const val NOTCHES = 4.0
private const val SWEEP = 150
private const val SETTLE_MILLIS = 300L

// The faster motion may land a frame or two differently; more than that is work that grew with the events.
private const val SLACK = 1.1

/** The work done at most once a frame of the screen, by kind, and over how many seconds of the motion it is done. */
private val ONCE_A_FRAME = mapOf("hover looks" to 1.0, "view steps" to 1.0, "camera changes" to 2.0, "model draws" to 3.3)
private const val FRAMES_SLACK = 4
private const val NANOS_PER_SECOND = 1_000_000_000L
