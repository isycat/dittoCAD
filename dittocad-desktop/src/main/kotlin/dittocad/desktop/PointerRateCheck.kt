package dittocad.desktop

import dittocad.ui.Session
import dittocad.ui.cameFromBehind
import dittocad.ui.composedSoFar
import dittocad.ui.holdBehind
import dittocad.ui.outBehind
import dittocad.ui.pointerWork
import dittocad.ui.shownFromBehind
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent

/**
 * The mouse's polling rate costs nothing, in the real window: the same motion over the model, hovering, panning with the
 * right button and zooming with the wheel, made once with [BASE_RATE] events a second and once with [FASTER] times as
 * many, does no more work: looks under the pointer, view steps, camera changes, compositions and model draws, each
 * within a frame or two of the slower's, or at most once a frame the window drew in that phase of the motion
 * ([ONCE_A_FRAME]), however long the window took over its events. Each event is posted to the window's queue as it
 * comes, as the system posts a mouse's, through the [pace] the app puts on them. Null where it holds; else what grew
 * with the rate.
 */
internal fun pointerRateCheck(target: java.awt.Component, session: Session, middle: Pair<Int, Int>, pace: PointerPace): String? {
    val camera = onWindow { session.view.camera }
    // Once first, uncounted, so neither is the first the app makes cold.
    motion(target, session, middle, BASE_RATE, pace)
    // Both made while nothing comes from behind: a collision found, or an evaluation done, during one motion and not the
    // other recomposed the interface for it, and Support Wabeco's faster motion counted 13% more compositions than its
    // slower as the collision search went on (2026-11-19). The search and measuring are held where they stand and the
    // piece out let come back, never the whole search waited for: the RC buggy's takes minutes, and a pair whose trace
    // never ended held the window check till it was stopped (2026-12-10).
    onWindow { session.holdBehind(true) }
    val (slow, fast, came) = try {
        WindowWaits.waitFor("the work out behind the window to come back") { Unit.takeIf { !onWindow { session.outBehind() } } }
        val shown = onWindow { session.shownFromBehind() }
        val slow = motion(target, session, middle, BASE_RATE, pace)
        val fast = motion(target, session, middle, BASE_RATE * FASTER, pace)
        Triple(slow, fast, onWindow { session.cameFromBehind(shown) })
    } finally {
        onWindow { session.holdBehind(false) }
    }
    if (came.isNotEmpty()) {
        return "something came from behind the window during the motions, though nothing worked behind it: ${came.joinToString()}"
    }
    // The view as it was, for the steps after.
    onWindow { session.view.camera = camera }
    println(
        "Window check: pointer rate, $BASE_RATE Hz: ${slow.said}; ${slow.handed} of ${slow.came} pointer events handed on " +
            "in ${slow.frames} frames; ${slow.sources}",
    )
    println(
        "Window check: pointer rate, ${BASE_RATE * FASTER} Hz: ${fast.said}; ${fast.handed} of ${fast.came} pointer events " +
            "handed on in ${fast.frames} frames; ${fast.sources}",
    )
    return grewWithRate(slow, fast)
}

/**
 * What of [fast]'s work grew with the pointer's rate over [slow]'s, null where none did, weighed phase by phase (hovering,
 * panning, the wheel) by the frames the window drew in each. The pace hands the pointer on once a frame at most, whatever
 * its rate: the faster mouse's, never over that. A phase whose events the window took longer over, as a flood of them is
 * posted, drew more frames and did once a frame's work in each of them: the frames it drew bound that work, never the
 * seconds the motion was meant to take, so neither how long the window took nor the screen's rate decides it (smoke-model
 * on 5712e03 drew 155 frames at 500 Hz against 730 at 40,000 Hz, and looked under the pointer 48 and 266 times). The slower mouse
 * may land under the screen's rate, a frame now and then with no event in it: its work is weighed as though it had come
 * every frame the faster did. Work done for each event handed on grows with the rate; work for each frame does not. The
 * interface composes for what a frame changed, the view turned or the pointer looked under, never for an event:
 * compositions are weighed by those frames, so a run that happened to turn the view in more frames is no growth, and
 * eight events a frame composing more than one is (PointerRateWorkTest, in the window's code).
 */
internal fun grewWithRate(slow: Motion, fast: Motion): String? = fast.phases.entries.firstNotNullOfOrNull { (name, phase) ->
    grewInPhase(name, slow.phases[name] ?: Phase.NONE, phase)
}

private fun grewInPhase(name: String, slow: Phase, fast: Phase): String? {
    // Weighed by the frames the window drew while it took the events, not by the seconds they were made in: a window
    // whose thread fell behind the faster mouse drew on until it had taken them all (Support Wabeco, 733 hand-ons
    // against 724 frames of the screen's 3 seconds, 2026-12-10).
    val frames = fast.frames + FRAMES_SLACK
    if (fast.handed > frames) {
        return "$name: with $FASTER times the pointer events ${fast.handed} were handed on, more than once a frame " +
            "(${fast.frames} frames)"
    }
    val behind = maxOf(1.0, fast.handed.toDouble() / maxOf(1L, slow.handed))
    val grew = fast.work.filter { (kind, count) ->
        val framed = if (kind in ONCE_A_FRAME) fast.frames + FRAMES_SLACK else null
        val changed = FOR_FRAMES[kind]?.let { causes -> framesChanged(slow, fast, causes) } ?: 1.0
        count > (slow.work[kind] ?: 0L) * maxOf(behind, changed) * SLACK + FRAMES_SLACK && (framed == null || count > framed)
    }
    return grew.takeIf { it.isNotEmpty() }?.let { more ->
        "$name: with $FASTER times the pointer events the same motion did more work: " +
            more.entries.joinToString { (kind, count) -> "$kind ${slow.work[kind]} → $count" } +
            " in ${slow.frames} and ${fast.frames} frames; composed: " +
            (slow.composed.keys + fast.composed.keys).sorted().joinToString { kind ->
                "$kind ${slow.composed[kind] ?: 0} → ${fast.composed[kind] ?: 0}"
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
private fun framesChanged(slow: Phase, fast: Phase, causes: List<String>): Double = causes.maxOf { cause ->
    (fast.work[cause] ?: 0L).toDouble() / maxOf(1L, slow.work[cause] ?: 0L)
}.coerceAtLeast(1.0)

/**
 * What one phase of a motion did: its [work] by kind, the pointer events [handed] on, what [composed], in [frames] frames,
 * [after] of them drawn once the last event was posted, while the window took what was left of them; its events posted
 * over [postedMillis], a second where nothing held the poster back.
 */
internal class Phase(
    val work: Map<String, Long>,
    val handed: Long,
    val composed: Map<String, Int>,
    val frames: Long,
    val after: Long = 0,
    val postedMillis: Long = 0,
) {
    companion object {
        val NONE = Phase(emptyMap(), 0, emptyMap(), 0)
    }
}

/** A motion, phase by phase, the pointer events that [came] to the pace, and how they were handed on ([sources]). */
internal class Motion(val phases: Map<String, Phase>, val came: Long, val sources: String = "") {
    val handed: Long get() = phases.values.sumOf { it.handed }
    val frames: Long get() = phases.values.sumOf { it.frames }

    /** Each phase's work and frames, in words. */
    val said: String get() = phases.entries.joinToString("; ") { (name, phase) ->
        "$name: ${phase.work.entries.joinToString { (kind, count) -> "$kind $count" }}, ${phase.handed} handed on in ${phase.frames} " +
            "frames, ${phase.after} of them after the last event was posted, posted over ${phase.postedMillis} ms"
    }
}

/** The motion, [rate] events a second: what work each phase of it did, and how many pointer events [pace] handed on of those that came. */
private fun motion(target: java.awt.Component, session: Session, middle: Pair<Int, Int>, rate: Int, pace: PointerPace): Motion {
    val byBefore = HashMap(pace.handedBy)
    val keptFramesBefore = pace.framesForKept
    val came = pace.came
    val queue = Toolkit.getDefaultToolkit().systemEventQueue
    fun send(event: MouseEvent) = queue.postEvent(event)
    val (x0, y0) = middle
    // Where the target is on the screen, found once: an event made without it asks the target for each, under the
    // window's tree lock, and a flood of them waited on the window's thread, which stretched the faster mouse's motion
    // to twice the frames (hovering and panning, never the wheel's turns, made with it) on the PC, 2026-12-11. The
    // system makes its events with where they are on the screen.
    val screen = onWindow { target.locationOnScreen }
    fun mouse(id: Int, x: Int, y: Int, modifiers: Int, button: Int) =
        MouseEvent(target, id, System.currentTimeMillis(), modifiers, x, y, screen.x + x, screen.y + y, 1, false, button)
    // Hovering across the model, then panning back across it with the right button held, each over a second.
    val hovering = phase(session, pace) {
        sweep(rate) { f -> send(mouse(MouseEvent.MOUSE_MOVED, x0 - SWEEP + (2 * SWEEP * f).toInt(), y0, 0, MouseEvent.NOBUTTON)) }
    }
    val panning = phase(session, pace) {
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
    }
    // The wheel, as many notches in and then out whatever the rate, a fast wheel reporting each in fractions.
    val wheeling = phase(session, pace) {
        val turns = rate
        sweep(turns) { f ->
            val rotation = (if (f < 0.5) -NOTCHES else NOTCHES) * 2.0 / turns
            send(
                MouseWheelEvent(
                    target, MouseEvent.MOUSE_WHEEL, System.currentTimeMillis(), 0, x0, y0, screen.x + x0, screen.y + y0, 0, false,
                    MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 0, rotation,
                ),
            )
        }
    }
    val keptFrames = pace.framesForKept - keptFramesBefore
    val by = pace.handedBy.mapValues { (why, count) -> count - (byBefore[why] ?: 0L) }.filterValues { it > 0 }
    val sources = "handed on: ${by.entries.joinToString { (why, count) -> "$count $why" }}; " +
        "$keptFrames frames of the window's clock for what was kept"
    return Motion(mapOf("hovering" to hovering, "panning" to panning, "the wheel" to wheeling), pace.came - came, sources)
}

/** What [events] posted to the window made it do, each event handed on run and what it asked of the window done. */
private fun phase(session: Session, pace: PointerPace, events: () -> Unit): Phase {
    val before = onWindow { session.pointerWork() }
    val composedBefore = onWindow { composedSoFar() }
    val framesBefore = WindowWaits.framesDrawn()
    val keptFramesBefore = pace.framesForKept
    val handed = pace.handed
    val start = System.nanoTime()
    events()
    val posting = System.nanoTime() - start
    val posted = WindowWaits.framesDrawn()
    WindowWaits.still()
    val after = onWindow { session.pointerWork() }
    val composed = onWindow { composedSoFar() }.mapValues { (name, count) -> count - (composedBefore[name] ?: 0) }.filterValues { it > 0 }
    // The frames of the window's clock: on the host, one that changes nothing on the screen is not presented, but it
    // ticks all the same and gives the pace its hand-on, so the frames are at least those presented and those the pace
    // was given; neither alone.
    val frames = maxOf(WindowWaits.framesDrawn() - framesBefore, pace.framesForKept - keptFramesBefore)
    return Phase(
        after.mapValues { (kind, count) -> count - (before[kind] ?: 0L) },
        pace.handed - handed,
        composed,
        frames,
        WindowWaits.framesDrawn() - posted,
        posting / NANOS_PER_MILLI,
    )
}

/** Calls [step] [rate] times evenly over a second, with how far through it is, from 0 to 1. */
private fun sweep(rate: Int, step: (Double) -> Unit) = spaced(rate, rate) { i -> step(i.toDouble() / rate) }

/**
 * Calls [step] [count] times, [perSecond] a second evenly apart, with its index: a mouse's reports at its rate. The
 * spacing is the input a check makes, the rate it measures or drives the window at, never a wait for an answer.
 */
internal fun spaced(count: Int, perSecond: Int, step: (Int) -> Unit) {
    val start = System.nanoTime()
    repeat(count) { i ->
        val due = start + i * NANOS_PER_SECOND / perSecond
        while (System.nanoTime() < due) Thread.onSpinWait()
        step(i)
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

// The faster motion may land a frame or two differently; more than that is work that grew with the events.
private const val SLACK = 1.1

/** The work done at most once a frame the window draws, by kind. */
private val ONCE_A_FRAME = setOf("hover looks", "view steps", "camera changes", "model draws", "turned draws")
private const val FRAMES_SLACK = 4

/**
 * Work done for what a frame changed, by kind, and the work that changes it: weighed by how often that was done. A turn
 * composes once for each frame drawn turned, however many times the camera was set in it: a slower run whose window was
 * held back set the camera twice in some frames, and weighed by its camera changes alone (76 sets in 63 turned frames
 * against the faster run's 266 in 264, 2026-11-25) it looked as though the faster composed more for each.
 */
private val FOR_FRAMES = mapOf("compositions" to listOf("turned draws", "camera changes", "hover looks"))

private const val NANOS_PER_SECOND = 1_000_000_000L
