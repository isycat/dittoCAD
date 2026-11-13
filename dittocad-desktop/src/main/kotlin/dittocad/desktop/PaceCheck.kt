package dittocad.desktop

import androidx.compose.runtime.withFrameNanos
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.Workspace
import kotlinx.coroutines.delay
import java.awt.Component
import java.awt.Frame
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** How long the orbit check waits after its file has opened before it turns the view. */
private const val SETTLE_MILLIS = 4000L

/** The longest the orbit check waits for its file to open. */
private const val OPEN_NANOS = 300_000_000_000L

/** How far the orbit check turns the view each window frame, in radians. */
private const val ORBIT_STEP = 0.01

private const val HALF = 0.5

/** How far from the window's middle the pointer sweeps, as a share of its size, and how it moves each frame. */
private const val SWEEP_REACH = 0.3
private const val SWEEP_STEP = 0.02
private const val SWEEP_RATIO = 1.7

/** How much the view is zoomed each frame, in and out in turn every [ZOOM_FRAMES] frames. */
private const val ZOOM_FACTOR = 1.01
private const val ZOOM_FRAMES = 60

/** A click every this many frames, and a switch of tab every this many. */
private const val CLICK_FRAMES = 12
private const val TAB_FRAMES = 40

private const val NANOS_IN_SECOND = 1_000_000_000L
private const val NANOS_IN_MILLI = 1e6

/** A frame that took longer than this, in milliseconds, is counted as late. */
private const val LATE_MILLIS = 8.0

/** The share of the frames the "1% low" is slower than. */
private const val LOW_SHARE = 0.99

/**
 * `--orbit-check <seconds> <file>`: measures the pace of the window's frames while the app does what a user does, each
 * for [seconds] seconds, and prints for each how many frames there were, how long the middle one, the slowest 1% and
 * the slowest of all took, and how many took over [LATE_MILLIS] ms: while the file
 * opens; the view turned with the window as it opened, the size of the screen and put back; the view zoomed; the pointer
 * swept over the model; faces clicked; the tab switched to the start page and back; the view turned by dragging. The
 * pointer is moved by mouse events posted inside the app, never the system's, and the window is far off every screen
 * and never takes the keyboard. The frames the GPU showed are printed
 * each second, with the longest wait between two (dittocad.frameStats).
 */
internal suspend fun orbitCheck(workspace: Workspace, seconds: Int, window: Frame) {
    val limit = seconds * NANOS_IN_SECOND
    // A large file takes long to open: its frames are measured until it has, and what it evaluates has settled.
    val opened = System.nanoTime()
    paced("opening") {
        (workspace.front == null || workspace.files?.opening == true || workspace.front?.evaluating == true) &&
            System.nanoTime() - opened < OPEN_NANOS
    }
    val session = checkNotNull(workspace.front) { "--orbit-check needs a file to open" }
    val turn = { _: Int -> session.view.camera = session.view.camera.orbited(ORBIT_STEP, 0.0) }
    paced("first turn after opening", limit, turn)
    delay(SETTLE_MILLIS)
    // The window stays off every screen: it is made the size of the screen and put back, never maximised onto it.
    val asOpened = window.size
    val screen = window.graphicsConfiguration.bounds.size
    listOf("as opened" to asOpened, "the size of the screen" to screen, "put back" to asOpened).forEach { (name, size) ->
        window.size = size
        paced("turning, $name (${window.width} x ${window.height})", limit, turn)
    }
    val target = checkNotNull(findLayer(window)) { "the window has no layer to point at" }.canvas
    paced("zooming", limit) { frame ->
        val factor = if (frame / ZOOM_FRAMES % 2 == 0) ZOOM_FACTOR else ZOOM_FACTOR.pow(-1)
        session.view.camera = session.view.camera.zoomed(factor, target.width * HALF, target.height * HALF, target.width, target.height)
    }
    pointerChecks(workspace, session, target, limit)
}

/** The checks that move the pointer over [target], and the switch of tab. */
private suspend fun pointerChecks(workspace: Workspace, session: Session, target: Component, limit: Long) {
    val held = InputEvent.BUTTON1_DOWN_MASK
    val left = MouseEvent.BUTTON1
    val none = MouseEvent.NOBUTTON

    fun mouse(id: Int, at: Pair<Int, Int>, modifiers: Int, button: Int) =
        target.dispatchEvent(MouseEvent(target, id, System.currentTimeMillis(), modifiers, at.first, at.second, 1, false, button))

    fun swept(frame: Int): Pair<Int, Int> {
        val turn = frame * SWEEP_STEP
        return (target.width * (HALF + SWEEP_REACH * cos(turn))).toInt() to
            (target.height * (HALF + SWEEP_REACH * sin(turn * SWEEP_RATIO))).toInt()
    }
    paced("pointer swept over the model", limit) { mouse(MouseEvent.MOUSE_MOVED, swept(it), 0, none) }
    paced("clicking faces", limit) { frame ->
        val at = swept(frame)
        mouse(MouseEvent.MOUSE_MOVED, at, 0, none)
        if (frame % CLICK_FRAMES == 0) {
            mouse(MouseEvent.MOUSE_PRESSED, at, held, left)
            mouse(MouseEvent.MOUSE_RELEASED, at, 0, left)
            mouse(MouseEvent.MOUSE_CLICKED, at, 0, left)
        }
    }
    val part = workspace.tabs.firstOrNull { it is Tab.Part && it.session === session }
    if (part != null) {
        paced("switching to the start page and back", limit) { frame ->
            if (frame % TAB_FRAMES == 0) workspace.show(if (frame / TAB_FRAMES % 2 == 0) Tab.Start else part)
        }
        workspace.show(part)
    }
    mouse(MouseEvent.MOUSE_PRESSED, swept(0), held, left)
    val drags = paced("turning by dragging", limit) { mouse(MouseEvent.MOUSE_DRAGGED, swept(it), held, none) }
    mouse(MouseEvent.MOUSE_RELEASED, swept(drags), 0, left)
}

/** Window frames for [nanos] nanoseconds, [each] run in every one, their pace printed under [name]; how many there were. */
private suspend fun paced(name: String, nanos: Long, each: (Int) -> Unit): Int {
    val start = System.nanoTime()
    return paced(name, each) { System.nanoTime() - start < nanos }
}

/** Window frames while [more], [each] run in every one, their pace printed under [name]; how many there were. */
private suspend fun paced(name: String, each: (Int) -> Unit = {}, more: () -> Boolean): Int {
    val took = ArrayList<Long>()
    var last = System.nanoTime()
    while (more()) {
        withFrameNanos { each(took.size) }
        val now = System.nanoTime()
        took += now - last
        last = now
    }
    if (took.isEmpty()) return 0
    // When it ended, by the clock: what a recording of the run is cut by.
    val ended = java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
    val sorted = took.sorted()
    val millis = { nanos: Long -> "%.1f".format(nanos / NANOS_IN_MILLI) }
    val late = took.count { it / NANOS_IN_MILLI > LATE_MILLIS }
    val seconds = took.sum().toDouble() / NANOS_IN_SECOND
    println(
        "orbit check, $name: ${took.size} window frames in ${"%.1f".format(seconds)} s, ${(took.size / seconds).toInt()} a second; " +
            "a frame took ${millis(sorted[sorted.size / 2])} ms in the middle, ${millis(sorted[(sorted.size * LOW_SHARE).toInt()])} ms " +
            "for the slowest 1%, ${millis(sorted.last())} ms at worst; $late over ${LATE_MILLIS.toInt()} ms; ended $ended",
    )
    return took.size
}
