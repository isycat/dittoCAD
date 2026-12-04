package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.application
import dittocad.render.gpuAheadTimes
import dittocad.render.wgpuLibraryDiffers
import dittocad.ui.APP_NAME
import dittocad.ui.App
import dittocad.ui.DesktopFiles
import dittocad.ui.DittoColorScheme
import dittocad.ui.EditWarmUp
import dittocad.ui.EngineThread
import dittocad.ui.EvaluateNow
import dittocad.ui.FilePreferences
import dittocad.ui.FileRequest
import dittocad.ui.InterfaceWarmUp
import dittocad.ui.ModelDrawing
import dittocad.ui.ModelSurface
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Tab
import dittocad.ui.ViewportTrace
import dittocad.ui.Workspace
import dittocad.ui.caught
import dittocad.ui.pointerWork
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.awt.EventQueue
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.io.File
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread

private const val WINDOW_WIDTH = 1443
private const val WINDOW_HEIGHT = 900

/** Far off every screen: the window is drawn and driven there, and never seen. */
internal const val OFF_SCREEN = -20_000

/** Where a check's window is put: dittocad.checkAt=x,y in the screen's points, else far off every screen. */
internal fun checkPlace(): Pair<Int, Int> =
    System.getProperty("dittocad.checkAt")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 }
        ?.let { it[0] to it[1] } ?: (OFF_SCREEN to OFF_SCREEN)

/**
 * A check's window: a tool window, so no button on the taskbar, never focused, at [checkPlace] off every screen, and the
 * app's icon wherever Windows shows one. Its kind is set as it is made, before Windows creates it, as it is fixed from
 * then on; its background is the app's, never Swing's white, wherever nothing is drawn yet (467).
 */
internal fun checkWindow(title: String) = ComposeWindow().apply {
    type = java.awt.Window.Type.UTILITY
    this.title = title
    iconImage = cardIcon()
    isAutoRequestFocus = false
    focusableWindowState = false
    val (x, y) = checkPlace()
    setBounds(x, y, WINDOW_WIDTH, WINDOW_HEIGHT)
    background = java.awt.Color(DittoColorScheme.background.toArgb())
    contentPane.background = background
}

/** How long the window's thread may take to answer after any step before the app counts as frozen. */
private const val ANSWER_SECONDS = 5L

private const val OPEN_LIMIT_SECONDS = 120L
private const val SHOW_LIMIT_SECONDS = 30L
private const val PAUSE_MILLIS = 50L

/** The share of a screenshot's middle the model must cover, in coloured pixels, as the UI check asks of its pictures. */
private const val SCREENSHOT_COVERED = 0.01

/** Clicks are tried on a grid this many window units apart, out from the viewport's middle, until one picks a face. */
private const val CLICK_GRID = 24
private const val CLICK_RINGS = 6

private const val HOVERS = 16
private const val HOVER_STEP = 15
private const val ORBIT_STEPS = 12
private const val ORBIT_X = 8
private const val ORBIT_Y = 3

// The orbit's steps sent with its press, at once: 34 pixels, past the touch slop at any scale the window is shown at.
private const val ORBIT_SLOP_STEPS = 4

/** How many times the window changes size in the resizing step, in bursts of [RESIZE_BURST] with no pause within one. */
private const val RESIZES = 600
private const val RESIZE_BURST = 4
private const val RESIZE_PAUSE_MILLIS = 3L

/** The sizes the window is taken through, in window units: a pixel or two apart, far apart, and as small as it goes. */
private val RESIZE_SIZES = listOf(
    1443 to 900, 1444 to 901, 1441 to 899, 1200 to 700, 1201 to 700, 640 to 480, 641 to 479, 1900 to 1100, 1899 to 1101,
    300 to 200, 1 to 1, 2 to 3, 1443 to 60, 180 to 900, 1443 to 900, 2400 to 1300, 2399 to 1300, 800 to 600,
)

/**
 * `--window-check <file> [file ...]`: the app in a real window as the exe opens it, its model presented by the GPU on
 * the window's own surface, but placed far off every screen, never focusable and with its settings in a throwaway
 * folder; it is driven by mouse events posted inside the app, never by the system's pointer. For each file in turn: it
 * opens and the GPU presents its model; the window's own pixels, as a bug report takes them, show the model; a click
 * picks a face; hovering and an orbit drag are each answered by the
 * window's thread within [ANSWER_SECONDS] and the orbit presents new frames; the start page and back present the model
 * again; the window then changes size [RESIZES] times without waiting for a frame, as one dragged by its edge quickly
 * does, after which the model is presented again and the GPU has refused nothing. Ends 0 where every step passed, 1
 * naming the file and the step that failed.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun windowCheck(files: List<String>, edits: List<String> = emptyList()): Nothing {
    require(files.isNotEmpty() || edits.isNotEmpty()) { "--window-check needs a file to open" }
    var awtWindow: java.awt.Window? = null
    // The pace the app puts on the pointer's events, as the exe does.
    val pace = PointerPace.install()
    val surface = surfaceDrawing({ awtWindow }, java.awt.Color(DittoColorScheme.background.toArgb()))
    // Its own folder for the run: gone when it ends however it ends, and the folders of runs killed earlier with it.
    val run = RunFolder("dittocad-window-check")
    val kept = run.path
    val desktopFiles = DesktopFiles()
    val workspace = checkWorkspace(kept, surface, desktopFiles) { awtWindow }
    // As the app opens with no file named: the warm-up's model evaluated on the engine's thread while the window opens.
    val warm = InterfaceWarmUp(workspace.evaluations.warming)
    var layer: SkiaLayer? = null
    // Anything that fails anywhere while the check runs fails it: in the app it would be said and take back what the
    // user was doing.
    val faults = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
    Thread.setDefaultUncaughtExceptionHandler { _, fault ->
        faults += fault
        fault.printStackTrace()
    }
    // A failure made in the window's composition once the files are checked: the documents must be written and reopen.
    val recovery = Recovery(kept.resolve("recovery"))
    val failing = mutableStateOf(false)
    val failed = java.util.concurrent.atomic.AtomicBoolean(false)
    val relaunched = java.util.concurrent.atomic.AtomicReference<java.nio.file.Path?>(null)
    thread(name = "window check", isDaemon = true) {
        val outcome = runCatching {
            val shown = waitFor("the window", SHOW_LIMIT_SECONDS) { layer }
            if (edits.isNotEmpty()) windowEdits(workspace, desktopFiles, edits, checkNotNull(awtWindow))
            files.forEach { file ->
                WindowRun(workspace, shown, File(file), surface, { awtWindow }, pace).check()
                faults.peek()?.let { stop("${File(file).name}: something failed as it opened and was used: $it") }
            }
            // The edit warm-up the app makes once a file opens, made here to the end: the AOT cache the exe's training
            // run trains on this check then holds what a user's first cut, pull and fillet resize run.
            if (edits.isEmpty() && !EditWarmUp.madeHolding()) stop("an edit of the edit warm-up did not hold")
            if (edits.isEmpty()) recovered(workspace, kept, failing, relaunched)
        }
        outcome.exceptionOrNull()?.let { failed ->
            System.err.println("Window check failed: ${(failed as? WindowCheckFailed)?.message ?: failed}")
            if (failed !is WindowCheckFailed) failed.printStackTrace()
        }
        // The window closed first, so nothing it writes as it closes (its preferences) comes after its folder goes; then
        // the folder, passed or failed: halting runs no shutdown hook that would.
        closeAndWait(awtWindow)
        run.close()
        Runtime.getRuntime().halt(if (outcome.isSuccess) 0 else 1)
    }
    application(exitProcessOnExit = false) {
        // A tool window: no button on the taskbar, never focused, far off every screen, and the app's icon wherever
        // Windows shows one. Its kind is set as it is made, before Windows creates it, as it is fixed from then on.
        val handler = WindowExceptionHandlerFactory {
            WindowExceptionHandler { fault ->
                workspace.caught(fault)
                if (fault.inComposition()) recovery.recover(workspace, fault) { relaunched.set(it) }
            }
        }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides handler) {
            CheckWindow(workspace, surface, warm, failing, failed) { window ->
                awtWindow = window
                layer = findLayer(window)
            }
        }
    }
    System.err.println("Window check failed: the window closed before the check ended")
    run.close()
    Runtime.getRuntime().halt(1)
    error("unreachable")
}

/**
 * The check's window: a tool window with no button on the taskbar, never focused, far off every screen, and the app's
 * icon wherever Windows shows one, its kind set as it is made, before Windows creates it, as it is fixed from then on.
 * Its composition fails once where [failing] asks, as a bug would fail it.
 */
@Composable
private fun ApplicationScope.CheckWindow(
    workspace: Workspace,
    surface: ModelSurface,
    warm: InterfaceWarmUp,
    failing: androidx.compose.runtime.State<Boolean>,
    failed: java.util.concurrent.atomic.AtomicBoolean,
    made: (ComposeWindow) -> Unit,
) {
    SwingWindow(
        create = { checkWindow("$APP_NAME window check") },
        dispose = ComposeWindow::dispose,
    ) {
        made(window)
        if (failing.value && failed.compareAndSet(false, true)) error("the window check's failure in composition")
        // As the app opens: the GPU and the interface warmed up after the first frame, while the first file opens.
        Opened(workspace, surface, card = null, warm)
        App(workspace, PictureWindow, rememberAppIcon())
    }
}

/**
 * A failure made in the window's composition, [failing], writes every document open and starts the app again on them:
 * here the start is caught ([relaunched]) and the documents reopened in a workspace of their own, each with its title.
 */
private fun recovered(
    workspace: Workspace,
    kept: java.nio.file.Path,
    failing: androidx.compose.runtime.MutableState<Boolean>,
    relaunched: java.util.concurrent.atomic.AtomicReference<java.nio.file.Path?>,
) {
    val titles = workspace.documents.map { it.title }
    EventQueue.invokeAndWait { failing.value = true }
    val manifest = waitFor("the documents written after a failure in the window's composition", SHOW_LIMIT_SECONDS) { relaunched.get() }
    val reopened = Workspace(null, FilePreferences(kept.resolve("reopened.properties")), DesktopFiles(), EvaluateNow, null, null)
    EventQueue.invokeAndWait { Recovery.restore(reopened, manifest, EvaluateNow) }
    val again = reopened.documents.map { it.title }
    if (again != titles) stop("after a failure in the window's composition the documents reopened as $again, not $titles")
    println("Window check: a failure in the window's composition wrote ${titles.size} documents and reopened them: $again")
}

/** The check's workspace, its preferences and bug reports kept in this run's own folder [kept], as the app keeps them. */
private fun checkWorkspace(kept: Path, surface: ModelDrawing, files: DesktopFiles, window: () -> java.awt.Window?) = Workspace(
    null,
    FilePreferences(kept.resolve("preferences.properties")),
    files,
    EngineThread(),
    null,
    surface,
    bugReports = reportsIn(kept, surface, window),
)

/** Makes each of [edits] in [window], as [WINDOW_EDITS] names them, in place of the check's own steps. */
private fun windowEdits(workspace: Workspace, files: DesktopFiles, edits: List<String>, window: java.awt.Window) {
    edits.firstOrNull { it !in WINDOW_EDITS }?.let { stop("unknown --ui-edit $it") }
    val target = waitFor("the component the window hears keys on", SHOW_LIMIT_SECONDS) { keyTarget(window) }
    val onWindow = { action: () -> Unit -> EventQueue.invokeAndWait(action) }
    val waitUntil = { what: String, done: () -> Boolean ->
        waitFor(what, OPEN_LIMIT_SECONDS) {
            var now = false
            EventQueue.invokeAndWait { now = done() }
            now.takeIf { it }
        }
        Unit
    }
    edits.forEach { edit ->
        when (edit) {
            FILLET_ENTER -> filletEnter(workspace, target, onWindow, waitUntil) { stop("$edit: $it") }
            MENU_ESCAPE -> menuEscape(workspace, window, onWindow, waitUntil) { stop("$edit: $it") }
            BUG_REPORT -> bugReport(workspace, target, onWindow, waitUntil) { stop("$edit: $it") }
            OWNER_LOOK -> ownerLook(workspace, window, onWindow, waitUntil) { stop("$edit: $it") }
            REPORT_MARKUP -> reportMarkup(workspace, window, target, WindowSteps(onWindow, waitUntil) { stop("$edit: $it") })
            FILE_PICKERS -> {
                val steps = WindowSteps(onWindow, waitUntil) { stop("$edit: $it") }
                filePickers(PickerWindow(workspace, files.picker, target, { pictureOf(window) }, steps))
            }
        }
    }
}

private class WindowCheckFailed(message: String) : Exception(message)

/** Closes [window] on the window's thread and waits for it, up to [CLOSE_LIMIT_SECONDS] where that thread is held. */
private fun closeAndWait(window: java.awt.Window?) {
    window ?: return
    val closed = CountDownLatch(1)
    EventQueue.invokeLater {
        runCatching { window.dispose() }
        closed.countDown()
    }
    closed.await(CLOSE_LIMIT_SECONDS, TimeUnit.SECONDS)
}

private fun stop(message: String): Nothing = throw WindowCheckFailed(message)

internal fun findLayer(component: Component): SkiaLayer? = when (component) {
    is SkiaLayer -> component
    is Container -> component.components.firstNotNullOfOrNull(::findLayer)
    else -> null
}

/** Waits for [value]; where it does not come, the failure says what came and, after it, [standing]: where things stood. */
private fun <T : Any> waitFor(what: String, seconds: Long, standing: () -> String = { "" }, value: () -> T?): T {
    val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
    while (System.nanoTime() < until) {
        value()?.let { return it }
        Thread.sleep(PAUSE_MILLIS)
    }
    stop("$what did not come within ${seconds}s" + standing().takeIf { it.isNotEmpty() }?.let { ". $it" }.orEmpty())
}

private class WindowRun(
    private val workspace: Workspace,
    private val layer: SkiaLayer,
    private val file: File,
    private val surface: ModelSurface,
    private val window: () -> java.awt.Window?,
    private val pace: PointerPace,
) {
    private val name = file.name

    private fun presented() = surface.presented

    fun check() {
        val asked = System.nanoTime()
        workspace.opened = { println("Window check: $it") }
        workspace.files?.request(FileRequest.OpenAt(file.absolutePath)) ?: stop("the desktop opens no files")
        val session = waitFor("$name to open", OPEN_LIMIT_SECONDS) { workspace.front?.takeIf { it.title == file.nameWithoutExtension } }
        answers("opening $name")
        presents("$name's model on the window's surface (the viewport stays blank)")
        println("Window check: $name's model was presented ${(System.nanoTime() - asked) / NANOS_PER_MILLI} ms after it was asked to open")
        // Where the GPU stood by then: a context made or a warm-up drawn after the open was asked held the model back.
        fun since(at: Long) = if (at == 0L) "never" else "${(at - asked) / NANOS_PER_MILLI} ms"
        println(
            "Window check: $name: the GPU's context made at ${since(
                surface.contextMadeAt,
            )}, its warm-up drawn at ${since(surface.warmedAt)}, from the ask",
        )
        val (aheadFrom, aheadMade) = gpuAheadTimes()
        val (warmAsked, shown, contextAsked) = surface.startMarks
        println(
            "Window check: $name: wgpu made ahead from ${since(aheadFrom)} to ${since(aheadMade)}, the warm-up asked at " +
                "${since(warmAsked)}, the surface showing at ${since(shown)}, the context asked at ${since(contextAsked)}, from the ask",
        )
        println("Window check: $name: the warm-up compiled ${surface.warmUpCompiled ?: "nothing yet"}")
        // The exe's wgpu library must be the one its kool reads: built from the repository's own patches.
        wgpuLibraryDiffers()?.let { stop("wgpu's library is not the repository's: $it") }
        // Measuring only: holds the check still once the model is shown, so live memory can be read at rest.
        System.getProperty("dittocad.check.restHold")?.toLongOrNull()?.let { Thread.sleep(TimeUnit.SECONDS.toMillis(it)) }
        val at = clickFace(session)
        pointerRateCheck(layer, session, at, pace)?.let { stop("$name: $it") }
        hover(at)
        orbit(session, at)
        // Once frames of the model, not only of its opening, have been presented: an orbit presents several.
        screenshot()
        holeShot(session)
        edgePicked(session)
        startPageAndBack(session, at)
        resize(session, at)
        println(
            "Window check: $name opened and was presented, a click picked a face, hover and orbit answered, after the start page and back an orbit presented it again",
        )
    }

    /**
     * The window's own pixels, taken as a bug report takes them (F12), show the model the GPU presented under the
     * interface, not only the interface: at least [SCREENSHOT_COVERED] of the picture's middle half is coloured.
     */
    private fun screenshot() {
        val picture = pictureOf(window(), surface::picture).getOrElse {
            stop("$name: a bug report could not take the window's pixels: ${it.message}")
        }
        val pixels = picture.toPixelMap()
        val looked = (picture.height / QUARTER until picture.height - picture.height / QUARTER step LOOK_STEP).flatMap { y ->
            (picture.width / QUARTER until picture.width - picture.width / QUARTER step LOOK_STEP).map { x -> x to y }
        }
        val share = looked.count { (x, y) -> coloured(pixels[x, y].toArgb()) }.toDouble() / looked.size
        val shown = "%.1f%% of its middle coloured".format(share * PERCENT)
        if (share < SCREENSHOT_COVERED) stop("$name: a bug report's screenshot of the window does not show the model ($shown)")
        println("Window check: a bug report's screenshot of $name is ${picture.width} × ${picture.height} pixels, $shown")
    }

    /**
     * A hole's rim looked into with the face it is cut in picked, where the owner saw black dots, saved as a picture
     * for a person to look at: in the folder `dittocad.windowCheck.pictures` names, or the temporary one.
     */
    private fun holeShot(session: Session) {
        val (top, camera) = onWindowThread { holeView(session) } ?: return println("Window check: $name has no hole to look into")
        onWindowThread {
            session.view.select(Selection.Faces(listOf(top)))
            session.view.camera = camera
        }
        presents("$name's hole looked into")
        val picture = pictureOf(window(), surface::picture).getOrElse {
            stop("$name: the hole's picture could not be taken: ${it.message}")
        }
        val folder = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
        val saved = folder.resolve("${file.nameWithoutExtension}-hole-rim.png")
        check(ImageIO.write(picture.toAwtImage(), "png", saved)) { "No PNG writer" }
        println("Window check: $name's hole rim, its face picked, looked into at 38 degrees: ${saved.absolutePath}")
    }

    /**
     * An edge picked, as a click on one picks it, and its inspector, sizes and words drawn: the deploy trains the app's
     * AOT cache on this check, and a first click on an edge loaded their classes on the window's thread, 107-175 ms
     * frames clicking on the Wabeco and the RC buggy (pace probe, 2026-12-03).
     */
    private fun edgePicked(session: Session) {
        val edge = onWindowThread { anEdge(session) } ?: return println("Window check: $name shows no edge to pick")
        onWindowThread { session.view.select(Selection.Edges(listOf(edge))) }
        // The edge lit is a frame of the model; the inspector is composed in the window frame before it.
        presents("$name's edge picked")
        answers("$name's edge picked")
        onWindowThread { session.view.select(Selection.Empty) }
        println("Window check: $name: an edge picked and its inspector drawn")
    }

    /** The GPU presents a frame more than it had within [SHOW_LIMIT_SECONDS]. */
    private fun presents(what: String) {
        val before = presented()
        onWindowThread { layer.needRedraw() }
        waitFor(what, SHOW_LIMIT_SECONDS, ::presenting) { presented().takeIf { it > before } }
    }

    /**
     * Clicks out from the window's middle until one picks a face: each click answered, a face picked within the rings. A
     * document of more than one part opens looked at whole, where a click on a face picks its part whole (owner report
     * 148), so a part picked so counts as the face picked.
     */
    private fun clickFace(session: Session): Pair<Int, Int> {
        val (cx, cy) = WINDOW_WIDTH / 2 to WINDOW_HEIGHT / 2
        val tries = (0..CLICK_RINGS).flatMap { ring ->
            (-ring..ring).flatMap { i -> (-ring..ring).map { j -> i to j } }.filter { (i, j) ->
                maxOf(kotlin.math.abs(i), kotlin.math.abs(j)) ==
                    ring
            }
        }.map { (i, j) -> cx + i * CLICK_GRID to cy + j * CLICK_GRID }
        for (at in tries) {
            mouse(MouseEvent.MOUSE_MOVED, at, 0)
            mouse(MouseEvent.MOUSE_PRESSED, at, InputEvent.BUTTON1_DOWN_MASK)
            mouse(MouseEvent.MOUSE_RELEASED, at, 0)
            mouse(MouseEvent.MOUSE_CLICKED, at, 0)
            answers("a click at $at on $name")
            if (onWindowThread { session.view.selection }.let { it is Selection.Faces || it is Selection.Part }) return at
        }
        stop("$name: no click near the viewport's middle picked a face or its part (last: ${onWindowThread { session.view.selection }})")
    }

    private fun hover(from: Pair<Int, Int>) = repeat(HOVERS) { step ->
        mouse(MouseEvent.MOUSE_MOVED, from.first + HOVER_STEP * step to from.second - HOVER_STEP * step / 2, 0)
        answers("hover ${step + 1} of $HOVERS on $name")
    }

    /**
     * Turns the view by a drag from near [at] and waits for it to be presented. The drag starts where no handle is: a
     * press on a handle, as a picked face shows one where it was picked, takes hold of the handle and turns nothing, so
     * nothing new is presented and the check read it as a view that had stopped (report 398), as a press on a part picked
     * whole drags the part. The view must have turned.
     */
    private fun orbit(session: Session, at: Pair<Int, Int>) {
        // A part picked whole is dragged by a press on it, as joints let it move, not orbited round: a document of parts
        // opens looked at whole and the click before picked one, so nothing is picked when the view is turned.
        onWindowThread { session.view.select(Selection.Empty) }
        val from = (0..CLICK_RINGS).map { at.first + it * CLICK_GRID to at.second + it * CLICK_GRID }.firstOrNull { point ->
            mouse(MouseEvent.MOUSE_MOVED, point, 0)
            answers("pointing at $point on $name")
            onWindowThread { session.view.overHandle } == null
        } ?: stop("$name: a handle under every place tried to turn the view from, near $at")
        val before = presented()
        val camera = onWindowThread { session.view.camera }
        val workBefore = onWindowThread { session.pointerWork() }.orEmpty()
        // The press and its first moves past the touch slop come together, as a hand's do: waited on one by one, a busy
        // window took longer over them than the hold time, the press counted as held still, and the list of what is
        // under it took the rest of the drag (Support Wabeco, 2026-11-25, with tests running beside it).
        mouse(MouseEvent.MOUSE_PRESSED, from, InputEvent.BUTTON1_DOWN_MASK, pause = false)
        repeat(ORBIT_STEPS) { step ->
            val past = step + 1 >= ORBIT_SLOP_STEPS
            mouse(
                MouseEvent.MOUSE_DRAGGED,
                from.first + ORBIT_X * (step + 1) to from.second + ORBIT_Y * (step + 1),
                InputEvent.BUTTON1_DOWN_MASK,
                pause = past,
            )
            if (past) answers("orbit step ${step + 1} on $name")
        }
        mouse(MouseEvent.MOUSE_RELEASED, from.first + ORBIT_X * ORBIT_STEPS to from.second + ORBIT_Y * ORBIT_STEPS, 0)
        answers("the end of the orbit on $name")
        if (onWindowThread { session.view.camera } == camera) {
            val (selection, held) = onWindowThread { session.view.selection to (session.view.through != null) } ?: (null to null)
            val work = onWindowThread { session.pointerWork() }.orEmpty().mapValues { (kind, count) -> count - (workBefore[kind] ?: 0L) }
            stop(
                "$name: a drag from $from did not turn the view (selection $selection, held-still list open: $held); " +
                    "the drag's work: $work; the viewport's last steps: ${onWindowThread { ViewportTrace.last() }}; " +
                    "what stands at $from, topmost last: ${onWindowThread { whatIsAt(window(), from) }}",
            )
        }
        waitFor("$name's orbit to present new frames", SHOW_LIMIT_SECONDS, ::presenting) { presented().takeIf { it > before } }
    }

    /** Where presenting stands: how often the viewport drew the model, what Compose renders with, and the surface. */
    private fun presenting(): String {
        val draws = onWindowThread { workspace.tabs.firstNotNullOfOrNull { (it as? Tab.Part)?.session?.pointerWork()?.get("model draws") } }
        return "The viewport drew its model $draws times; Compose renders with ${layer.renderApi}; ${surface.standing}"
    }

    /**
     * Changes the window's size [RESIZES] times from this thread, in bursts with no pause, while the GPU's own thread
     * presents a frame for each size it hears of: the window's surface is out of date again and again between being
     * configured and being drawn on, which ended the process (owner, 2026-11-16). The process is still here after it,
     * the window answers, the model is presented at the size the window had first, and the GPU has refused nothing.
     */
    private fun resize(session: Session, at: Pair<Int, Int>) {
        val frame = window() ?: stop("the window is gone")
        val (presentedBefore, skippedBefore) = presented() to surface.skipped
        val askedBefore = surface.asked
        repeat(RESIZES) { step ->
            val (width, height) = RESIZE_SIZES[step % RESIZE_SIZES.size]
            frame.setSize(width, height)
            if (step % RESIZE_BURST == RESIZE_BURST - 1) Thread.sleep(RESIZE_PAUSE_MILLIS)
        }
        frame.setSize(WINDOW_WIDTH, WINDOW_HEIGHT)
        answers("$name's window changing size $RESIZES times")
        orbit(session, at)
        if (surface.refusals > 0) stop("$name: the GPU refused ${surface.refusals} of what it was asked, last: ${surface.lastRefusal}")
        println(
            "Window check: $name's window changed size $RESIZES times: ${presented() - presentedBefore} frames presented, " +
                "${surface.skipped - skippedBefore} left undrawn as the surface was out of date, none refused; " +
                "the surface was ${surface.asked - askedBefore}",
        )
    }

    private fun startPageAndBack(session: Session, at: Pair<Int, Int>) {
        onWindowThread { workspace.show(Tab.Start) }
        answers("showing the start page")
        val part = workspace.tabs.firstOrNull { it is Tab.Part && it.session === session } ?: stop("$name's tab is gone")
        onWindowThread { workspace.show(part) }
        answers("showing $name again")
        // The surface keeps its last frame and an unchanged one is not presented again: turning the view must present.
        orbit(session, at)
    }

    /** The window's thread answers within [ANSWER_SECONDS]: else the app is frozen. */
    private fun answers(after: String) {
        val answered = CountDownLatch(1)
        EventQueue.invokeLater { answered.countDown() }
        if (!answered.await(
                ANSWER_SECONDS,
                TimeUnit.SECONDS,
            )
        ) {
            stop("the window did not answer within ${ANSWER_SECONDS}s after $after (frozen)")
        }
    }

    private fun <T> onWindowThread(action: () -> T): T? {
        var result: T? = null
        val done = CountDownLatch(1)
        EventQueue.invokeLater {
            result = action()
            done.countDown()
        }
        if (!done.await(ANSWER_SECONDS, TimeUnit.SECONDS)) stop("the window did not answer within ${ANSWER_SECONDS}s (frozen)")
        return result
    }

    /** A mouse event posted inside the app, at [at] in the window's own units, to the component Compose listens on. */
    private fun mouse(id: Int, at: Pair<Int, Int>, modifiers: Int, pause: Boolean = true) {
        EventQueue.invokeLater {
            val target = layer.canvas
            val button = if (id == MouseEvent.MOUSE_MOVED || id == MouseEvent.MOUSE_DRAGGED) MouseEvent.NOBUTTON else MouseEvent.BUTTON1
            target.dispatchEvent(MouseEvent(target, id, System.currentTimeMillis(), modifiers, at.first, at.second, 1, false, button))
        }
        if (pause) Thread.sleep(PAUSE_MILLIS)
    }
}

// The system property naming the folder the window check saves its pictures in.
private const val CLOSE_LIMIT_SECONDS = 10L
internal const val PICTURES_PROPERTY = "dittocad.windowCheck.pictures"

/**
 * What the interface shows at [at], in the window's own units: every piece whose bounds hold it, outermost first, each
 * by its tag, words or description where it has one; what a drag there that reached nothing landed on.
 */
@OptIn(androidx.compose.runtime.tooling.ComposeToolingApi::class)
private fun whatIsAt(window: java.awt.Window?, at: Pair<Int, Int>): String {
    val compose = window as? androidx.compose.ui.awt.ComposeWindow ?: return "no Compose window"
    val scale = compose.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    val point = androidx.compose.ui.geometry.Offset((at.first * scale).toFloat(), (at.second * scale).toFloat())
    val found = mutableListOf<String>()
    fun visit(node: androidx.compose.ui.semantics.SemanticsNode, depth: Int) {
        if (!node.boundsInWindow.contains(point)) return
        val config = node.config
        val tag = config.getOrNullOf(androidx.compose.ui.semantics.SemanticsProperties.TestTag)
        val text = config.getOrNullOf(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString(" ")?.take(WORDS_SHOWN)
        val said = config.getOrNullOf(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString(" ")
        val name = listOfNotNull(tag, text, said).joinToString(" / ").ifEmpty { "#${node.id}" }
        found += "$depth:$name ${node.boundsInWindow}"
        node.children.forEach { visit(it, depth + 1) }
    }
    compose.semanticsOwners.forEach { owner -> visit(owner.unmergedRootSemanticsNode, 0) }
    return found.takeLast(SHOWN_AT_POINT).joinToString(" | ").ifEmpty { "nothing" }
}

private fun <T> androidx.compose.ui.semantics.SemanticsConfiguration.getOrNullOf(
    key: androidx.compose.ui.semantics.SemanticsPropertyKey<T>,
): T? = if (contains(key)) get(key) else null

private const val WORDS_SHOWN = 60
private const val SHOWN_AT_POINT = 12
