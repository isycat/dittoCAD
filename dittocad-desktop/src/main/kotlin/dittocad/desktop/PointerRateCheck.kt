package dittocad.desktop

import dittocad.ui.Session
import dittocad.ui.cameFromBehind
import dittocad.ui.composedSoFar
import dittocad.ui.pointerWork
import dittocad.ui.shownFromBehind
import dittocad.ui.workingBehind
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
    // Both made while nothing came from behind: a collision found, or an evaluation done, during one motion and not the other
    // recomposed the interface for it, and Support Wabeco's faster motion counted 13% more compositions than its slower
    // as the collision search went on (2026-11-19). Made again where something came, as the search may run for minutes.
    // What works behind let finish first, as far as it does in [SETTLE_MOST]: a search that goes on longer still leaves
    // pairs quiet between its collisions.
    val settling = System.nanoTime()
    while (onWindow { session.workingBehind() } && System.nanoTime() - settling < SETTLE_MOST) Thread.sleep(LOOK_MILLIS)
    var came = emptyList<String>()
    val (slow, fast) = (1..QUIET_TRIES).firstNotNullOfOrNull {
        val shown = onWindow { session.shownFromBehind() }
        val slow = motion(layer, session, middle, BASE_RATE, pace)
        val fast = motion(layer, session, middle, BASE_RATE * FASTER, pace)
        came = onWindow { session.cameFromBehind(shown) }
        (slow to fast).takeIf { came.isEmpty() }
    } ?: return "something came from behind the window during each of $QUIET_TRIES pairs of motions, the last: " +
        came.joinToString() + (if (onWindow { session.workingBehind() }) "; still at work behind" else "")
    // The view as it was, for the steps after.
    onWindow { session.view.camera = camera }
    println("Window check: pointer rate, $BASE_RATE Hz: ${slow.work}, ${slow.handed} of ${slow.came} pointer events handed on")
    println("Window check: pointer rate, ${BASE_RATE * FASTER} Hz: ${fast.work}, ${fast.handed} of ${fast.came} pointer events handed on")
    return grewWithRate(slow, fast, pace.perSecond)
}

/**
 * What of [fast]'s work grew with the pointer's rate over [slow]'s, null where none did. The pace hands the pointer on
 * once a frame at most, whatever its rate: the faster mouse's, never over that. The slower mouse may land under the
 * screen's rate, a frame now and then with no event in it, as on a heavy model whose frames come late (the RC buggy's
 * 662 of 723 frames): its work is weighed as though it had come every frame the faster did. Work done for each event
 * handed on grows with the rate; work for each frame does not. The interface composes for what a frame changed, the
 * view turned or the pointer looked under, never for an event: compositions are weighed by those frames, so a run that
 * happened to turn the view in more frames (Support Wabeco's 568 and 650 on 32eee8c, its picked face's sizes following
 * each) is no growth, and eight events a frame composing more than one is (PointerRateWorkTest, in the window's code).
 */
internal fun grewWithRate(slow: Motion, fast: Motion, perSecond: Long): String? {
    val frames = MOTION_SECONDS * perSecond + FRAMES_SLACK
    if (fast.handed > frames) return "with $FASTER times the pointer events ${fast.handed} were handed on, more than once a frame ($frames)"
    val behind = maxOf(1.0, fast.handed.toDouble() / maxOf(1L, slow.handed))
    val grew = fast.work.filter { (kind, count) ->
        val framed = ONCE_A_FRAME[kind]?.let { seconds -> seconds * perSecond + FRAMES_SLACK }
        val changed = FOR_FRAMES[kind]?.let { causes -> framesChanged(slow, fast, causes) } ?: 1.0
        count > (slow.work[kind] ?: 0L) * maxOf(behind, changed) * SLACK + FRAMES_SLACK && (framed == null || count > framed)
    }
    return grew.takeIf { it.isNotEmpty() }?.let { more ->
        "with $FASTER times the pointer events the same motion did more work: " +
            more.entries.joinToString { (kind, count) -> "$kind ${slow.work[kind]} → $count" } +
            "; composed: " + (slow.composed.keys + fast.composed.keys).sorted().joinToString { name ->
                "$name ${slow.composed[name] ?: 0} → ${fast.composed[name] ?: 0}"
            }
    }
}

/**
 * How many times as often [fast] did what the cause of [causes] that grew most counts as [slow] did, at least once. Each
 * cause composes for itself: a turn of the view composes the picked face's sizes and handles, a look under the pointer
 * what it lights, so their sum weighs the one that grew by the one that did not. A run whose window was held back, as
 * the exe is while it is trained for its start (ed649af's, 63 frames a second turning against the faster run's 165),
 * turned the view in fewer frames and composed as much for each of them, and is no growth.
 */
private fun framesChanged(slow: Motion, fast: Motion, causes: List<String>): Double = causes.maxOf { cause ->
    (fast.work[cause] ?: 0L).toDouble() / maxOf(1L, slow.work[cause] ?: 0L)
}.coerceAtLeast(1.0)

internal class Motion(val work: Map<String, Long>, val came: Long, val handed: Long, val composed: Map<String, Int>)

/** The motion, [rate] events a second: what work it did, and how many pointer events [pace] handed on of those that came. */
private fun motion(layer: SkiaLayer, session: Session, middle: Pair<Int, Int>, rate: Int, pace: PointerPace): Motion {
    val before = onWindow { session.pointerWork() }
    val composedBefore = onWindow { composedSoFar() }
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
    val composed = onWindow { composedSoFar() }.mapValues { (name, count) -> count - (composedBefore[name] ?: 0) }.filterValues { it > 0 }
    return Motion(after.mapValues { (kind, count) -> count - (before[kind] ?: 0L) }, pace.came - came, pace.handed - handed, composed)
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
private const val FASTER = 80
private const val NOTCHES = 4.0
private const val SWEEP = 150
private const val SETTLE_MILLIS = 300L
private const val QUIET_TRIES = 6
private const val SETTLE_MOST = 180_000_000_000L
private const val LOOK_MILLIS = 100L

// The faster motion may land a frame or two differently; more than that is work that grew with the events.
private const val SLACK = 1.1

/** The work done at most once a frame of the screen, by kind, and over how many seconds of the motion it is done. */
private val ONCE_A_FRAME = mapOf(
    "hover looks" to 1.0,
    "view steps" to 1.0,
    "camera changes" to 2.0,
    "model draws" to 3.3,
    "turned draws" to 3.3,
)
private const val FRAMES_SLACK = 4

/**
 * Work done for what a frame changed, by kind, and the work that changes it: weighed by how often that was done. A turn
 * composes once for each frame drawn turned, however many times the camera was set in it: a slower run whose window was
 * held back set the camera twice in some frames, and weighed by its camera changes alone (76 sets in 63 turned frames
 * against the faster run's 266 in 264, 2026-11-25) it looked as though the faster composed more for each.
 */
private val FOR_FRAMES = mapOf("compositions" to listOf("turned draws", "camera changes", "hover looks"))

// Hovering, panning and the wheel, a second each.
private const val MOTION_SECONDS = 3
private const val NANOS_PER_SECOND = 1_000_000_000L
