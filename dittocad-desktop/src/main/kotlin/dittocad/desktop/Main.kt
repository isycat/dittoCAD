package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import com.isycat.compose.startup.OpeningCard
import com.isycat.compose.ui.TitleBarWindow
import com.isycat.compose.ui.WindowsTitleBar
import com.isycat.compose.ui.rememberTitleBarWindow
import com.isycat.compose.ui.rememberWindowStateIn
import dittocad.render.ReadbackImage
import dittocad.render.SurfaceAsked
import dittocad.render.startGpuAhead
import dittocad.ui.APP_NAME
import dittocad.ui.App
import dittocad.ui.DesktopFiles
import dittocad.ui.DittoColorScheme
import dittocad.ui.DrawingCommands
import dittocad.ui.EditWarmUp
import dittocad.ui.EngineThread
import dittocad.ui.FilePreferences
import dittocad.ui.FileRequest
import dittocad.ui.FileShelf
import dittocad.ui.InterfaceWarmUp
import dittocad.ui.ModelDrawing
import dittocad.ui.ModelSurface
import dittocad.ui.OrbitStarts
import dittocad.ui.PrintShelf
import dittocad.ui.ReportFolders
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.caught
import dittocad.ui.handleKey
import dittocad.ui.selectHoleWall
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.ContainerEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import javax.imageio.ImageIO
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * Skia's frame watcher asks for a whole collection every 30 s once a thousand frames are drawn, which at 240 Hz is
 * always: a 49 ms pause each time, measured (2026-11-16). Native memory is freed by the collections the app makes anyway,
 * so it never asks. Skiko keeps the watcher to itself, so its threshold is set by name; a skiko without it asks nothing.
 */
private fun neverCollectOnASchedule() {
    runCatching {
        val watcher = Class.forName("org.jetbrains.skiko.FrameWatcher")
        val instance = watcher.getField("INSTANCE").get(null)
        watcher.getMethod("setMinFramesToRenderer", Int::class.javaPrimitiveType).invoke(instance, Int.MAX_VALUE)
    }
}

/**
 * Gives every window the app makes the app's background as it is made, before Windows creates it: a window given it
 * only once shown painted its first frame white under the interface (owner, 2026-11-18). A
 * window made by a check is given it as it is made too ([checkWindow]).
 */
private fun darkWindows(background: java.awt.Color) = Toolkit.getDefaultToolkit().addAWTEventListener(
    { event ->
        val container = (event as? ContainerEvent)?.container
        val window = container?.let { SwingUtilities.getWindowAncestor(it) ?: it as? java.awt.Window }
        if (window != null && !window.isDisplayable && window.background != background) {
            window.background = background
            (window as? RootPaneContainer)?.contentPane?.background = background
        }
    },
    AWTEvent.CONTAINER_EVENT_MASK,
)

/** The check [launch] asks for, run in place of the app: each ends the process. */
private fun runCheck(launch: Launch) {
    launch.gpuCheck?.let { gpuCheck(it, launch.files) }
    if (launch.mcpCheck) mcpCheck(launch.files)
    launch.uiCheck?.let { uiCheck(it, launch.files, launch.uiEdits) }
    if (launch.windowCheck) windowCheck(launch.files, launch.uiEdits)
}

/**
 * Opens the app in a window on the start page, its title bar the app's own on Windows, with the opening card showing
 * what it is doing until the window has drawn, and opens each file named after it, as a double click on one names it.
 * With `--snapshot <png> [--select-hole] [--palette] [--card <png>]` it instead opens the files named, renders the
 * window's content, and the opening card's face, off-screen to images and exits, so they can be checked without a
 * screen ([Launch]).
 */
fun main(args: Array<String>) {
    val launch = Launch.of(args).also { neverCollectOnASchedule() }
    startHome(launch)
    // The driver is set up for Direct3D while the app starts, not by the window's first frame on the window's thread.
    Direct3DStart.start()
    // So is wgpu: its library, its instance and the adapters it finds, ready for the GPU's context on the window.
    startGpuAhead()
    darkWindows(java.awt.Color(DittoColorScheme.background.toArgb()))
    if (launch.orbitCheck != null) System.setProperty("dittocad.frameStats", "true")
    runCheck(launch)
    launch.snapshot?.let { return writeSnapshots(it, launch.files) }
    // What the app writes to its error stream, and what its native libraries do, is kept from here on.
    val kept = appHome(launch.checking).also(::keepErrors)
    // A window thread held a second or more writes where every thread stands, so a freeze arrives with its cause.
    FreezeWatch(kept)
    // The pointer's moves and wheel turns reach the interface once a frame, whatever the mouse's polling rate.
    PointerPace.install()
    val timings = kept.resolve("opening-timings")
    // The run of a check shows nothing on the screen: no opening card, and its window far off it.
    val card = if (launch.orbitCheck == null) OpeningCard.show(dittoCard(), cardIcon(), OPENING_STEPS, timings) else null
    // The window file dialogs are modal to, once it is open.
    var frame: java.awt.Window? = null
    val preferences = FilePreferences(kept.resolve("preferences.properties"))
    val engine = EngineThread()
    val drawing = if (launch.gpuReadback) gpuDrawing() else surfaceDrawing({ frame }, java.awt.Color(DittoColorScheme.background.toArgb()))
    logOrbitStarts(launch, kept, drawing)
    val workspace = desktopWorkspace(preferences, DesktopFiles(), engine, drawing, reportsIn(kept, drawing) { frame })
    warmEditsOnceOpen(launch, workspace, OpenTimes(kept.resolve("open-times")))
    launch.recover?.let { Recovery.restore(workspace, Path.of(it), engine) }
    val recovery = Recovery(kept.resolve("recovery"))
    val (warm, warmed) = warmUpAndOpen(launch, workspace, engine)
    card?.step(OPENING_WINDOW)
    application {
        val icon = rememberAppIcon()
        // Closing the window asks first when a part has changes not saved.
        val close = { if (workspace.documents.none(Session::dirty)) exitApplication() else workspace.quitting = true }
        // Keys nothing in the window took, should the keyboard rest outside its content, still reach the keymap.
        val keys = { event: KeyEvent -> handleKey(workspace, event) }
        val seconds = launch.orbitCheck
        if (seconds != null) {
            // The check's window is never seen: a tool window with no button on the taskbar, never focused, far off every
            // screen (or where dittocad.checkAt=x,y puts it, off every screen too, just past the edge of the screen it is
            // paced by: windows are paced by the screen nearest them).
            SwingWindow(onKeyEvent = keys, create = { checkWindow("$APP_NAME orbit check") }, dispose = ComposeWindow::dispose) {
                SideEffect { frame = window }
                Opened(workspace, drawing, card = null, warm, warmed)
                LaunchedEffect(Unit) {
                    // The window closes however the check ends: one that failed never stays on the screen.
                    try {
                        orbitCheck(workspace, seconds, window, surfaceCounts(drawing)) { (drawing as? ModelSurface)?.warmed ?: true }
                    } finally {
                        exitApplication()
                    }
                }
                LaunchedEffect(Unit) { PointerPace.installed?.handOnFrames() }
                App(workspace, PictureWindow, icon, quit = ::exitApplication)
            }
            return@application
        }
        // Where the window was left last time, or centred the first time.
        val state = rememberWindowStateIn(kept.resolve("window"), DpSize(1440.dp, 900.dp))
        CaughtWindow(workspace, state, icon, close, keys, recovery) {
            // The window's own background, dark as the app is, shows wherever nothing is drawn yet.
            window.background = java.awt.Color(DittoColorScheme.background.toArgb()).also { window.contentPane.background = it }
            SideEffect { frame = window }
            val titleBar = rememberTitleBarWindow(state, close, background = DittoColorScheme.background)
            LaunchedEffect(Unit) { WindowsTitleBar.setDarkMode(window, enabled = true) }
            // After the title bar, whose caption comes off as the window opens, ahead of the interface's turn.
            val placed = rememberAtOpeningPlace(window, state)
            Opened(workspace, drawing, card, warm, warmed, laidOut = placed)
            LaunchedEffect(Unit) { PointerPace.installed?.handOnFrames() }
            if (placed) App(workspace, titleBar, icon, quit = ::exitApplication)
        }
    }
}

/**
 * The app's window, where a fault never shows as a bare dialog nor closes it: it is logged, what was under way is taken
 * back, and the tab says so (report 593); one that fails the window's composition reopens the app ([Recovery]). Faults on
 * other threads go the same way.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ApplicationScope.CaughtWindow(
    workspace: Workspace,
    state: WindowState,
    icon: Painter?,
    onCloseRequest: () -> Unit,
    onKeyEvent: (KeyEvent) -> Boolean,
    recovery: Recovery,
    content: @Composable FrameWindowScope.() -> Unit,
) {
    val faults = remember(workspace) {
        Thread.setDefaultUncaughtExceptionHandler { _, fault -> workspace.caught(fault) }
        WindowExceptionHandlerFactory {
            WindowExceptionHandler { fault ->
                workspace.caught(fault)
                // A failure in the window's composition stops the window for good: the documents are written and the
                // app started again on them ([Recovery]).
                if (fault.inComposition() && recovery.recover(workspace, fault, ::relaunch)) exitProcess(0)
            }
        }
    }
    CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides faults) {
        Window(onCloseRequest = onCloseRequest, title = APP_NAME, icon = icon, state = state, onKeyEvent = onKeyEvent, content = content)
    }
}

/**
 * Records how long each file took to open, and makes the edits a user makes first ahead on a model of their own once
 * the first file has opened, or at once where the app opens on its start page ([EditWarmUp]).
 */
private fun warmEditsOnceOpen(launch: Launch, workspace: Workspace, openTimes: OpenTimes) {
    workspace.opened = { time ->
        openTimes.record(time)
        EditWarmUp.start()
    }
    if (launch.files.isEmpty() && launch.recover == null) EditWarmUp.start()
}

/**
 * Opens the files named at launch, at once or ([Launch.afterWarmUp]) once the warm-up has ended, which it answers with
 * the warm-up and what is done after it. With no file to open first, the engine evaluates the warm-up's model while the
 * window opens: the file opened from the start page then finds kotl's library set up and the evaluator warm. A file
 * named at launch goes first, unless it is opened after the warm-up, as from the start page.
 */
private fun warmUpAndOpen(launch: Launch, workspace: Workspace, engine: EngineThread): Pair<InterfaceWarmUp?, () -> Unit> {
    val named = { launch.files.forEach { workspace.files?.request(FileRequest.OpenAt(File(it).absolutePath)) } }
    if (!launch.afterWarmUp) named()
    val waits = launch.files.isEmpty() || launch.afterWarmUp
    val warm = if (waits && launch.recover == null) InterfaceWarmUp(engine.warming) else null
    return warm to (if (launch.afterWarmUp) named else ({}))
}

/**
 * As the window comes to show, the GPU makes ready all a model's first picture and first turns need, and the interface a
 * first pick composes is warmed a frame at a time ([warmUp], an [InterfaceWarmUp]) until a file opens, its model
 * evaluated on the engine's thread: from launch where [warmUp] was made then, else from the first composition. Once the
 * interface is [laidOut] and its first frame has drawn, the opening [card] closes.
 */
@Composable
internal fun Opened(
    workspace: Workspace,
    drawing: ModelDrawing,
    card: OpeningCard?,
    warmUp: InterfaceWarmUp? = null,
    warmed: () -> Unit = {},
    laidOut: Boolean = true,
) {
    // The interface's first frame has drawn by the time the second one starts.
    if (laidOut) {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            withFrameNanos { }
            card?.close()
        }
    }
    LaunchedEffect(Unit) {
        // The warm-up's model is evaluated on the engine's thread from now, where it was not from launch.
        val warm = warmUp ?: InterfaceWarmUp(workspace.evaluations.warming)
        // The GPU's context is made and the warm-up drawn on the frames' thread as the window comes to show, beside the
        // window's first frame and a file opening, not after them: in the smoothing the view draws in alone, those nobody
        // chose compiling their own when chosen.
        (drawing as? ModelSurface)?.warmUp(workspace.viewing.smoothing)
        // The first frame has drawn by the time the second one starts.
        withFrameNanos { }
        // The window's own device holds the driver set up from here: the one made ahead goes.
        Direct3DStart.release()
        withFrameNanos { }
        // And what the window composes for a first pick, a frame of it between the window's own, until a file opens.
        val opened = workspace.documents.size
        warm.run(stop = { workspace.documents.size != opened || workspace.files?.opening == true }) { withFrameNanos { } }
        warmed()
    }
}

/** Opens [files] in a workspace of their own, the last in front, and draws what [snapshot] asks for. */
private fun writeSnapshots(snapshot: Launch.Snapshot, files: List<String>) {
    val workspace = openedWorkspace(files)
    if (snapshot.selectHole) selectHoleWall(checkNotNull(workspace.front) { "--select-hole needs a file to open" })
    workspace.paletteOpen = snapshot.palette
    writeSnapshot(workspace, File(snapshot.picture))
    snapshot.card?.let { card ->
        check(ImageIO.write(dittoCard().image(cardIcon(), OPENING_WORKSPACE, 0f), "png", File(card))) { "No PNG writer" }
    }
    snapshot.drawing?.let { drawing ->
        check(workspace.runCommand(DrawingCommands.NEW_DRAWING)) { "--drawing needs a file to open" }
        writeSnapshot(workspace, File(drawing))
    }
}

/** A workspace with [files] opened, in order, the last in front; the start page alone when none is named. */
fun openedWorkspace(files: List<String>): Workspace {
    // The model is drawn by the GPU as each frame of the picture is, on the calling thread.
    val model = ReadbackImage()
    val workspace = Workspace(documentFiles = DesktopFiles(), modelDrawing = { canvas, frame, _ -> model.draw(canvas, frame) })
    val parts = checkNotNull(workspace.files) { "The desktop opens files" }
    runBlocking { files.forEach { parts.perform(FileRequest.OpenAt(File(it).absolutePath)) } }
    parts.failure?.let { error(it) }
    return workspace
}

/** Renders the app's content off-screen at [width] by [height] pixels into a PNG file. */
fun writeSnapshot(workspace: Workspace, file: File, width: Int = 1440, height: Int = 900) {
    val scene = ImageComposeScene(width, height, Density(1f)) { App(workspace, PictureWindow, rememberAppIcon()) }
    try {
        scene.render()
        val image = scene.render(SETTLE_NANOS)
        file.parentFile?.mkdirs()
        file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    } finally {
        scene.close()
    }
}

private const val SETTLE_NANOS = 100_000_000L

/** The window a snapshot is a picture of: its title bar is drawn as the window's own, and its buttons are never pressed. */
internal object PictureWindow : TitleBarWindow {
    override val isMaximized = false

    override fun minimize() = Unit

    override fun toggleMaximized() = Unit

    override fun close() = Unit
}

/** The window's workspace with what this machine offers it, serving MCP clients where the user turned that on. */
private fun desktopWorkspace(
    preferences: FilePreferences,
    files: DesktopFiles,
    engine: EngineThread,
    drawing: ModelDrawing,
    reports: ReportFolders,
) = Workspace(
    null,
    preferences,
    files,
    engine,
    WindowsFileOpeners.here(),
    drawing,
    HidMotion.started(),
    McpServer(),
    reports,
    DesktopSlicers(),
).also { it.mcp.resume() }

/**
 * Each drag that turns or pans the view, how long its start took to show and what else was at work, in the log beside
 * the errors in [kept]: a person's drags, never a check's.
 */
private fun logOrbitStarts(launch: Launch, kept: Path, drawing: ModelDrawing) {
    if (!launch.checking) OrbitStarts.log = OrbitLog(kept, times = { (drawing as? ModelSurface)?.presentTimes })
}

/** Whether the app runs one of its checks, not for a person. */
internal val Launch.checking: Boolean get() = orbitCheck != null || windowCheck || uiCheck != null || mcpCheck || uiEdits.isNotEmpty()

/**
 * The folder the app keeps its errors, freezes, preferences, timings and reports in: the user's own `.dittocad`, except
 * for a check, whose run has one of its own ([checkHome]), so no automated run ever writes among the user's files (a
 * deploy's checks and a pace probe's runs filed reports, freezes and error logs in the owner's, 2026-11-26).
 */
internal fun appHome(
    checking: Boolean,
    userHome: String = System.getProperty("user.home"),
    process: Long = ProcessHandle.current().pid(),
): Path = if (checking) checkHome(userHome, process) else Path.of(userHome, ".dittocad")

/** Bug reports kept in [kept], beside the error log, unless the user chose elsewhere, of what [window] shows. */
internal fun reportsIn(kept: Path, drawing: ModelDrawing, window: () -> java.awt.Window?) =
    ReportFolders(kept.resolve(REPORTS).toString(), runningBuild(), kept.resolve(LOG)) {
        pictureOf(window()) { (drawing as? ModelSurface)?.picture() }
    }

/** The folder, beside the error log, bug reports go in unless the user chose another. */
internal const val REPORTS = "reports"

/** The folder, in the app's own, the meshes made ahead for Print wait in ([FileShelf]). */
private const val PRINT_SHELF = "cache/print-meshes"

/**
 * Sets up the app's own folder before anything asks for it. A check writes only in a folder of its own run, its temporary
 * files too. The meshes made ahead for Print wait for Print in files there, out of the app's memory, in a check's run
 * too, which measures them.
 */
private fun startHome(launch: Launch) {
    if (launch.checking) startCheckHome()
    PrintShelf.installed = FileShelf(appHome(launch.checking).resolve(PRINT_SHELF))
}

/** The manifest's entry for the commit the jar was built from. */
private const val GIT_COMMIT = "Git-Commit"

/**
 * The commit the running jar was built from, as its manifest keeps it, or what is running where there is no jar, as
 * when Gradle runs the app.
 */
private fun runningBuild(): String = runCatching {
    val jar = Path.of(Workspace::class.java.protectionDomain.codeSource.location.toURI())
    JarFile(jar.toFile()).use { it.manifest.mainAttributes.getValue(GIT_COMMIT) }
}.getOrNull()?.let { "commit $it" } ?: "run from the source, not an installed build"

/** The counts of [drawing]'s surface as they are when asked, where it draws on a surface of its own. */
private fun surfaceCounts(drawing: Any?): () -> SurfaceCounts = {
    (drawing as? ModelSurface).let {
        SurfaceCounts(
            it?.presented ?: 0,
            it?.skipped ?: 0,
            it?.asked ?: SurfaceAsked(),
            it?.presentMode ?: "",
            it?.presentTimes,
            it?.stoodIn ?: 0,
            it?.packedOnFramesThread ?: 0,
            it?.joinedOnFramesThread ?: 0,
            it?.joinedAside ?: 0,
        )
    }
}

/**
 * Starts the app again on the documents [manifest] names ([Recovery]): the exe as it was started, or the JVM with the
 * arguments it was given, where it runs from a build.
 */
private fun relaunch(manifest: Path) {
    val info = ProcessHandle.current().info()
    val command = info.command().orElse(null) ?: return
    val given = info.arguments().orElse(emptyArray()).toList()
    val args = if (command.endsWith(".exe", ignoreCase = true) && !command.endsWith("java.exe", ignoreCase = true)) emptyList() else given
    ProcessBuilder(listOf(command) + args + listOf(Launch.RECOVER, manifest.toString())).inheritIO().start()
}
