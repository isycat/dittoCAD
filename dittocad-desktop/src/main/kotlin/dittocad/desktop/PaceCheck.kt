// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.runtime.withFrameNanos
import dittocad.model.document.BlendFeature
import dittocad.model.document.FeatureId
import dittocad.render.GpuHeld
import dittocad.render.HeldGeometry
import dittocad.render.Pace
import dittocad.render.PresentTimes
import dittocad.render.SurfaceAsked
import dittocad.render.wgpuHeldSaid
import dittocad.render.wgpuMemorySaid
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.Workspace
import dittocad.ui.chamferPickedEdge
import dittocad.ui.enterAssembly
import dittocad.ui.update
import dittocad.ui.workingBehind
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import kotlinx.coroutines.delay
import java.awt.Component
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Bodies of a part tried for a chamfer before the next part is. */
private const val CHAMFER_BODIES = 5

/** The most parts looked into for a chamfer. */
private const val CHAMFER_PARTS = 3

/** The chamfer the check makes, and the sizes it is dragged through, in millimetres. */
private const val CHAMFER_FIRST = "0.2 mm"
private const val CHAMFER_SMALLEST = 0.2
private const val CHAMFER_STEP = 0.05
private const val CHAMFER_SIZES = 20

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

/** A frame longer than this is told by the stall watch: a few in each phase, and each slower than those told. */
private const val STALL_NANOS = 40_000_000L
private const val STALLS_TOLD = 3
private const val MOST_STALLS_TOLD = 8

/** How many of a phase's late frames have their anatomy told. */
private const val ANATOMIES_TOLD = 16

/** A frame over this, a refresh at 60 Hz, has its anatomy told. */
private const val ANATOMY_NANOS = 16_700_000L

private const val NANOS_IN_SECOND = 1_000_000_000L
private const val NANOS_IN_MILLI = 1e6

/** A frame that took longer than this, in milliseconds, is counted as late. */
private const val LATE_MILLIS = 8.0

/** The share of the frames the "1% low" is slower than. */
private const val LOW_SHARE = 0.99

/** Turns started by a drag, the pointer's rest and press before each, how far it is dragged a pixel a millisecond, the move mid-drag compared, and how long after the last move each waits. */
private const val ORBIT_STARTS = 6
private const val REST_MILLIS = 400L
private const val PRESS_MILLIS = 30L
private const val DRAG_PIXELS = 60
private const val MID_PIXEL = 40
private const val SETTLE_AFTER_MILLIS = 400L
private const val GIVE_UP_NANOS = 3_000_000_000L
private const val DEFAULT_REFRESH = 60L
private const val BYTES_IN_MB = 1L shl 20

/** How long the window is left untouched at the end, past a collection's few seconds of waiting. */
private const val REST_NANOS = 20_000_000_000L

/**
 * `--orbit-check <seconds> <file>`: measures the pace of the window's frames while the app does what a user does, each
 * for [seconds] seconds, and prints for each how many frames there were, how long the middle one, the slowest 1% and
 * the slowest of all took, and how many took over [LATE_MILLIS] ms: while the file
 * opens; the view turned with the window as it opened, the size of the screen and put back; the view zoomed; the pointer
 * swept over the model; faces clicked; the tab switched to the start page and back, and a part entered and left, again once nothing works behind the window;
 * the view turned by dragging. Each phase prints what it allocated, all threads' and the window's own. The
 * pointer is moved by mouse events posted inside the app, never the system's, and the window is far off every screen
 * and never takes the keyboard. The frames the GPU showed are printed
 * each second, with the longest wait between two (dittocad.frameStats), and for each phase how evenly the model's own
 * frames reached its surface: the waits between two, the screen's refreshes missed, of them those where the window's
 * thread gave nothing new in time, and how long after the window gave a state its frame was presented. Off every screen
 * Windows lets a Fifo surface present only every other refresh: there, half the screen's rate is its full pace.
 */
internal suspend fun orbitCheck(
    workspace: Workspace,
    seconds: Int,
    window: Frame,
    surface: () -> SurfaceCounts = { SurfaceCounts(0, 0) },
    warmed: () -> Boolean,
) {
    surfaceNow = surface
    watch = StallWatch.asked()
    // Where the watch is not asked for, each slow frame is told by what the window's thread did in it, nothing sampled.
    anatomy = if (watch == null) findLayer(window)?.let(::FrameAnatomy) else null
    // The refresh the model's frames are measured against: the screen's nearest the window, off-screen as it is.
    refreshPeriod = window.graphicsConfiguration.device.displayMode.refreshRate.takeIf { it > 0 }?.let { NANOS_IN_SECOND / it } ?: 0L
    val limit = seconds * NANOS_IN_SECOND
    // A large file takes long to open: its frames are measured until it has, and what it evaluates has settled.
    val opened = System.nanoTime()
    paced("opening") {
        (workspace.front == null || workspace.files?.opening == true || workspace.front?.evaluating == true) &&
            System.nanoTime() - opened < OPEN_NANOS
    }
    // As the app starts on its start page and is warmed up before a file is opened: the file named here opens at once.
    val warming = System.nanoTime()
    paced("warming up") { !warmed() && System.nanoTime() - warming < OPEN_NANOS }
    val session = checkNotNull(workspace.front) { "--orbit-check needs a file to open" }
    // The screen the window is paced by: the one nearest it, off-screen as it is.
    val output = window.graphicsConfiguration.device
    println("orbit check: the window is at ${window.x}, ${window.y}, by ${output.iDstring}, ${output.displayMode.refreshRate} Hz")
    val turn = { _: Int -> session.view.camera = session.view.camera.orbited(ORBIT_STEP, 0.0) }
    paced("first turn after opening", limit, turn)
    delay(SETTLE_MILLIS)
    // The window stays off every screen: it is made the size of the screen and put back, never maximised onto it.
    val asOpened = window.size
    val screen = window.graphicsConfiguration.bounds.size
    // It grows upwards, its bottom edge kept: a window just past a screen's top edge stays off it.
    val bottom = window.y + window.height
    listOf("as opened" to asOpened, "the size of the screen" to screen, "put back" to asOpened).forEach { (name, size) ->
        window.setBounds(window.x, bottom - size.height, size.width, size.height)
        paced("turning, $name (${window.width} x ${window.height})", limit, turn)
    }
    val target = checkNotNull(findLayer(window)) { "the window has no layer to point at" }.canvas
    val beforeZooming = session.view.camera
    paced("zooming", limit) { frame ->
        val factor = if (frame / ZOOM_FRAMES % 2 == 0) ZOOM_FACTOR else ZOOM_FACTOR.pow(-1)
        session.view.camera = session.view.camera.zoomed(factor, target.width * HALF, target.height * HALF, target.width, target.height)
    }
    // The model where it was before zooming, so the pointer sweeps over it, not past it.
    session.view.camera = beforeZooming
    pointerChecks(workspace, session, target, limit, turn)
    session.view.select(Selection.Empty)
    orbitStarts(session, target, "with the work behind the window as it is")
    // Again once nothing works behind the window, so what a start costs is told apart from what that work takes.
    val settling = System.nanoTime()
    while (session.workingBehind() && System.nanoTime() - settling < OPEN_NANOS) delay(SETTLE_AFTER_MILLIS)
    orbitStarts(session, target, "with nothing at work behind the window")
    switching(workspace, session, limit, ", with nothing at work behind the window")
    // Untouched, as a person leaves a file open: what the app keeps of the memory it took once nothing works.
    paced("at rest", REST_NANOS) {}
    watch?.close()
    anatomy?.let {
        println("orbit check, who asked Swing to paint:")
        println(it.askersSaid())
    }
    anatomy?.close()
}

/**
 * The tab switched to the start page and back, and a part entered and left, each phase's name ending in [after]: once
 * as a person does it while the file's work goes on, and once with nothing at work, where what a switch allocates is
 * the switch's alone.
 */
private suspend fun switching(workspace: Workspace, session: Session, limit: Long, after: String) {
    val part = workspace.tabs.firstOrNull { it is Tab.Part && it.session === session }
    if (part != null) {
        paced("switching to the start page and back$after", limit) { frame ->
            if (frame % TAB_FRAMES == 0) workspace.show(if (frame / TAB_FRAMES % 2 == 0) Tab.Start else part)
        }
        workspace.show(part)
    }
    enteringAPart(session, limit, after)
}

/**
 * A part of [session]'s document entered and left in turn, as a double click on it and Back do: another part than the
 * one open where a part is open, else the first. Nothing where the document holds no other part to enter.
 */
private suspend fun enteringAPart(session: Session, limit: Long, after: String) {
    val view = session.view
    val (inPart, active, assembly) = Triple(view.inPart, session.active, view.assembly)
    val entered = session.document.parts.map { it.id }.firstOrNull { !inPart || it != active } ?: return
    val leave = { if (assembly != null) view.enterAssembly(assembly) else view.enterPart(active.takeIf { inPart }) }
    paced("entering a part and leaving it$after", limit) { frame ->
        if (frame % TAB_FRAMES == 0) if (frame / TAB_FRAMES % 2 == 0) view.enterPart(entered) else leave()
    }
    leave()
}

/**
 * A chamfer made as a person makes one: a part opened, a face of it picked and the chamfer asked for on one of its
 * edges; the first part, body and face that take one. Null where none does.
 */
private suspend fun chamferInSomePart(session: Session): FeatureId? {
    // The first few parts with a volume of more than one face, as the whole shows them: opening each of the RC buggy's
    // 642 parts in turn placed the others again for each, five minutes of work behind the window.
    val whole = session.view.drawing
    val chamferable = session.view.shown.bodies.filter { it.body.faces.size > 1 }.map { whole.partOf(it.id) }.distinct().take(CHAMFER_PARTS)
    for (part in session.document.parts.filter { it.id in chamferable }) {
        session.view.enterPart(part.id)
        withFrameNanos { }
        val scene = session.view.shown
        for (shown in scene.bodies.filter { session.view.drawing.partOf(it.id) == part.id }.take(CHAMFER_BODIES)) {
            val faces = shown.body.faces
            val face = faces.firstOrNull { f -> faces.any { o -> o !== f && o.edges.any { it in f.edges } } } ?: continue
            session.view.select(FaceKey(shown.id, face))
            session.chamferPickedEdge(CHAMFER_FIRST)?.let { return it }
        }
    }
    return null
}

/**
 * A chamfer on an edge of a face of the model, its size changed every other frame while the view turns, as its
 * handle is dragged: every frame has something new to show, so a refresh it misses is one the app could not keep up
 * with. Skipped where the picked face has no edge to chamfer.
 */
private suspend fun chamferCheck(session: Session, limit: Long, turn: (Int) -> Unit) {
    val chamfer = chamferInSomePart(session)
    if (chamfer == null) {
        println("orbit check: no chamfer, as no part took one on an edge of its first faces")
        return
    }
    // Held as one drag, as dragging its handle holds it.
    session.beginGesture()
    paced("editing a chamfer while turning", limit) { frame ->
        turn(frame)
        if (frame % 2 == 0) {
            val size = CHAMFER_SMALLEST + CHAMFER_STEP * (frame / 2 % CHAMFER_SIZES)
            session.update(chamfer) { feature ->
                (feature.definition as? BlendFeature)?.let { feature.copy(definition = it.copy(size = "%.2f mm".format(size))) } ?: feature
            }
        }
    }
    session.endGesture()
}

/** The checks that move the pointer over [target], and the switch of tab. */
private suspend fun pointerChecks(workspace: Workspace, session: Session, target: Component, limit: Long, turn: (Int) -> Unit) {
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
    chamferCheck(session, limit, turn)
    switching(workspace, session, limit, "")
    // Pressed on the bare view's middle with nothing picked, so the drag turns the view: on a picked face's handle, a
    // size or a panel, it would drag that instead, and the view would not turn at all.
    session.view.select(Selection.Empty)
    withFrameNanos { }
    val middle = target.width / 2 to target.height / 2
    val dragged = { frame: Int ->
        swept(frame).let { (x, y) -> swept(0).let { (x0, y0) -> middle.first + x - x0 to middle.second + y - y0 } }
    }
    mouse(MouseEvent.MOUSE_PRESSED, middle, held, left)
    val drags = paced("turning by dragging", limit) { mouse(MouseEvent.MOUSE_DRAGGED, dragged(it), held, none) }
    mouse(MouseEvent.MOUSE_RELEASED, dragged(drags), 0, left)
}

/**
 * Turns started by a drag as a hand starts them, through the window's own event queue and so its pointer pace: the
 * pointer rests, is pressed, and moves a pixel a millisecond, as a 1000 Hz mouse reports. For each start it prints how
 * long, and how many of the screen's refreshes, from the move that left the dead zone to the window frame that turned
 * the view and to the first frame presented after it; and the same for a move in the middle of the drag, which is what
 * a start should cost.
 */
private suspend fun orbitStarts(session: Session, target: Component, how: String) {
    val probe = OrbitStartProbe(session, target, refreshPeriod.takeIf { it > 0 } ?: (NANOS_IN_SECOND / DEFAULT_REFRESH))
    val handedBefore = PointerPace.installed?.handed ?: 0L
    repeat(ORBIT_STARTS) { start ->
        val drag = probe.drag()
        val first = drag.turned.firstOrNull()?.second ?: 0
        println(
            "orbit check, orbit start ${start + 1} $how: the view first turned with pixel $first moved; from the move that left the " +
                "dead zone (pixel $first): ${probe.said(drag, first)}; from pixel $MID_PIXEL, mid-drag: ${probe.said(drag, MID_PIXEL)}",
        )
    }
    println("orbit check, orbit starts $how: ${(PointerPace.installed?.handed ?: 0L) - handedBefore} pointer events handed on")
}

/** When each move of a drag was posted, a pixel at a time, and the window frames that turned the view, with the last pixel posted by each. */
private class OrbitDrag(val posted: LongArray, val turned: List<Pair<Long, Int>>)

/** Drags from the middle of [target] as [orbitStarts] does, through the window's own event queue, and says how long each took to show. */
private class OrbitStartProbe(private val session: Session, private val target: Component, private val refresh: Long) {
    private val queue = Toolkit.getDefaultToolkit().systemEventQueue
    private val middle = target.width / 2 to target.height / 2

    private fun post(id: Int, x: Int, modifiers: Int, button: Int) =
        queue.postEvent(MouseEvent(target, id, System.currentTimeMillis(), modifiers, x, middle.second, 1, false, button))

    /** The pointer rested, pressed, dragged a pixel a millisecond and let go: when each move went, and the frames that turned. */
    suspend fun drag(): OrbitDrag {
        val held = InputEvent.BUTTON1_DOWN_MASK
        post(MouseEvent.MOUSE_MOVED, middle.first, 0, MouseEvent.NOBUTTON)
        delay(REST_MILLIS)
        post(MouseEvent.MOUSE_PRESSED, middle.first, held, MouseEvent.BUTTON1)
        delay(PRESS_MILLIS)
        val posted = LongArray(DRAG_PIXELS + 1)
        val mover = Thread {
            for (pixel in 1..DRAG_PIXELS) {
                posted[pixel] = System.nanoTime()
                post(MouseEvent.MOUSE_DRAGGED, middle.first + pixel, held, MouseEvent.NOBUTTON)
                Thread.sleep(1)
            }
        }.apply { start() }
        val turned = turnedWhile(posted) { mover.isAlive }
        mover.join()
        post(MouseEvent.MOUSE_RELEASED, middle.first + DRAG_PIXELS, 0, MouseEvent.BUTTON1)
        delay(SETTLE_AFTER_MILLIS)
        return OrbitDrag(posted, turned)
    }

    /** The window frames, polled each frame while [moving], whose camera differs from the frame's before, with the last pixel [posted] by then. */
    private suspend fun turnedWhile(posted: LongArray, moving: () -> Boolean): List<Pair<Long, Int>> {
        var camera = session.view.camera
        val turned = ArrayList<Pair<Long, Int>>()
        while (moving() || turned.isEmpty()) {
            withFrameNanos { }
            val now = System.nanoTime()
            if (session.view.camera != camera) {
                camera = session.view.camera
                turned += now to ((1..DRAG_PIXELS).lastOrNull { posted[it] in 1..now } ?: 0)
            }
            if (posted[1] > 0 && now - posted[1] > GIVE_UP_NANOS) break
        }
        return turned
    }

    /** How long from the move of [pixel] of [drag] to the frame that turned the view for it, and to that frame on the screen. */
    fun said(drag: OrbitDrag, pixel: Int): String {
        val from = drag.posted[pixel]
        val frame = drag.turned.firstOrNull { it.second >= pixel }?.first ?: return "never turned"
        val shown = surfaceNow().times?.firstBegunSince(frame)
        return "turned ${ms(frame - from)}, presented ${shown?.let { ms(it - from) } ?: "not seen"}"
    }

    private fun ms(nanos: Long) = "%.1f ms (%.1f refreshes)".format(nanos / NANOS_IN_MILLI, nanos.toDouble() / refresh)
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
    val began = last
    val surfaceBefore = surfaceNow()
    val allocatedBefore = allocated()
    val eachBefore = allocatedByThread()
    val ownBefore = threads.currentThreadAllocatedBytes
    // When the slowest frame ended, by the clock: what a recording of the run is searched at.
    var worst = 0L to java.time.LocalTime.now()
    var told = 0
    var slowestTold = 0L
    var cpuLast = threads.currentThreadCpuTime
    var anatomyTold = 0
    while (more()) {
        withFrameNanos { each(took.size) }
        val now = System.nanoTime()
        val cpu = threads.currentThreadCpuTime
        took += now - last
        if (now - last > worst.first) worst = now - last to java.time.LocalTime.now()
        // The first few slow frames, and after them each slower than any told: the worst of a phase is always told.
        val worth = told < STALLS_TOLD || now - last > slowestTold
        if (now - last > STALL_NANOS && worth && told < MOST_STALLS_TOLD) {
            told++
            slowestTold = maxOf(slowestTold, now - last)
            watch?.tell(name, last, now)
        }
        if (now - last > ANATOMY_NANOS && anatomyTold < ANATOMIES_TOLD) {
            anatomy?.let { println("orbit check, $name, a frame of ${it.said(last, now, cpu - cpuLast)}") }
            anatomyTold++
        }
        cpuLast = cpu
        last = now
    }
    if (took.isEmpty()) return 0
    // When it ended, by the clock: what a recording of the run is cut by.
    val ended = java.time.LocalTime.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
    val sorted = took.sorted()
    val worstEnded = worst.second.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
    val surface = surfaceNow()
    val millis = { nanos: Long -> "%.1f".format(nanos / NANOS_IN_MILLI) }
    val late = took.count { it / NANOS_IN_MILLI > LATE_MILLIS }
    val seconds = took.sum().toDouble() / NANOS_IN_SECOND
    println(
        "orbit check, $name: ${took.size} window frames in ${"%.1f".format(seconds)} s, ${(took.size / seconds).toInt()} a second; " +
            "a frame took ${millis(sorted[sorted.size / 2])} ms in the middle, ${millis(sorted[(sorted.size * LOW_SHARE).toInt()])} ms " +
            "for the slowest 1%, ${millis(sorted.last())} ms at worst, ending $worstEnded; $late over ${LATE_MILLIS.toInt()} ms; " +
            "ended $ended; the model's surface presented ${surface.presented - surfaceBefore.presented} frames, " +
            "skipped ${surface.skipped - surfaceBefore.skipped}, presenting ${surface.presentMode}; its surface was " +
            "${surface.asked - surfaceBefore.asked}; ${surface.stoodIn - surfaceBefore.stoodIn} frames stood in for a scene not yet " +
            "ready for the GPU, ${surface.packedOnFramesThread - surfaceBefore.packedOnFramesThread} meshes made ready on its thread, " +
            "${surface.joinedOnFramesThread - surfaceBefore.joinedOnFramesThread} batches joined on it, " +
            "${surface.joinedAside - surfaceBefore.joinedAside} joined aside",
    )
    surface.times?.since(began, refreshPeriod)?.let { println("orbit check, $name, the model's frames: ${paceSaid(it, seconds)}") }
    heldSaid(name, allocatedBefore, ownBefore, eachBefore)
    wgpuHeldSaid()?.let { println("orbit check, $name, wgpu holds $it") }
    println("orbit check, $name, wgpu's own GPU memory: ${wgpuMemorySaid()}")
    buffersSaid(name)
    HeldGeometry.said()?.let { println("orbit check, $name, the views hold for the GPU: $it") }
    return took.size
}

/**
 * What the GPU and the heap hold after phase [name], and what it allocated since all threads had allocated
 * [allocatedBefore], the window's [ownBefore] and each [eachBefore]: all, the window's own, and the threads that most.
 */
private fun heldSaid(name: String, allocatedBefore: Long, ownBefore: Long, eachBefore: Map<Long, Long>) {
    val held = GpuHeld.now()
    val heap = Runtime.getRuntime()
    println(
        "orbit check, $name, the GPU holds ${held.buffers / BYTES_IN_MB} MB of buffers and " +
            "${held.textures / BYTES_IN_MB} MB of textures; " +
            "the heap is ${heap.totalMemory() / BYTES_IN_MB} MB, " +
            "${(heap.totalMemory() - heap.freeMemory()) / BYTES_IN_MB} MB of it in use; " +
            "${(allocated() - allocatedBefore) / BYTES_IN_MB} MB allocated, " +
            "${(threads.currentThreadAllocatedBytes - ownBefore) / BYTES_IN_MB} MB of it on the window's thread; " +
            "most on ${mostAllocating(eachBefore)}",
    )
}

/** What the JVM holds outside its heap for buffers handed to native code, kool's vertex data among it, said for [name]. */
private fun buffersSaid(name: String) =
    java.lang.management.ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean::class.java).forEach { pool ->
        println("orbit check, $name, ${pool.count} ${pool.name} buffers hold ${pool.memoryUsed / BYTES_IN_MB} MB")
    }

/** The threads' allocation counts: what a phase allocated, all threads' and the window's own. */
private val threads = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

/** The bytes every live thread has allocated so far. */
private fun allocated(): Long = threads.totalThreadAllocatedBytes

/** The bytes each live thread has allocated so far, by its id. */
private fun allocatedByThread(): Map<Long, Long> {
    val ids = threads.allThreadIds
    return ids.zip(threads.getThreadAllocatedBytes(ids).asIterable()).toMap()
}

/** The threads that allocated most since [before], each with what it allocated: who makes the collector run. */
private fun mostAllocating(before: Map<Long, Long>): String = allocatedByThread()
    .map { (id, bytes) -> id to bytes - (before[id] ?: 0L) }
    .sortedByDescending { it.second }.take(THREADS_TOLD)
    .joinToString { (id, bytes) -> "${threads.getThreadInfo(id)?.threadName ?: "a thread gone"} ${bytes / BYTES_IN_MB} MB" }

private const val THREADS_TOLD = 4

/** [pace], of frames presented over [seconds] seconds, in words and milliseconds. */
internal fun paceSaid(pace: Pace, seconds: Double): String {
    val millis = { nanos: Long -> "%.1f".format(nanos / NANOS_IN_MILLI) }
    val refresh = if (refreshPeriod > 0) "${NANOS_IN_SECOND / refreshPeriod} Hz" else "a screen of unknown rate"
    return "${pace.frames} presented, ${(pace.frames / seconds).toInt()} a second; a wait between two of " +
        "${millis(pace.waits.middle)} ms in the middle, ${millis(pace.waits.low)} ms for the slowest 1%, ${millis(pace.waits.worst)} ms " +
        "at worst; ${pace.misses.missed - pace.misses.windowMissed} refreshes of $refresh missed with a new state waiting, " +
        "${pace.misses.windowMissed} passed with nothing new from the window (late, or nothing changed); presented " +
        "${millis(pace.latency.middle)} ms after the window gave it in the middle, ${millis(pace.latency.low)} ms for the slowest 1%, " +
        "${millis(pace.latency.worst)} ms at worst; made on the GPU's thread in ${millis(pace.making.middle)} ms in the middle, " +
        "${millis(pace.making.low)} ms for the slowest 1%, ${millis(pace.making.worst)} ms at worst" +
        if (pace.dropped) "; of the last frames only" else ""
}

/**
 * How many frames the model's own surface has presented, how many it was given but skipped, and what asking it for
 * their textures came to, since it was made; when each was presented.
 */
internal class SurfaceCounts(
    val presented: Int,
    val skipped: Int,
    val asked: SurfaceAsked = SurfaceAsked(),
    val presentMode: String = "",
    val times: PresentTimes? = null,
    val stoodIn: Int = 0,
    val packedOnFramesThread: Int = 0,
    val joinedOnFramesThread: Int = 0,
    val joinedAside: Int = 0,
)

/** How long the screen the window is paced by takes to refresh, in nanoseconds: 0 where it does not say. */
private var refreshPeriod = 0L

// Where the threads stood in slow frames, where asked for (-Ddittocad.stallWatch=true).
private var watch: StallWatch? = null

// What the window's thread did in slow frames, where the watch is not asked for.
private var anatomy: FrameAnatomy? = null

// The model surface's counts as the check runs: none where the model is not drawn on a surface of its own.
private var surfaceNow: () -> SurfaceCounts = { SurfaceCounts(0, 0) }
