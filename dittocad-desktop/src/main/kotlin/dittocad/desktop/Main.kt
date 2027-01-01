package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.Window
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.startup.OpeningCard
import com.isycat.editormodule.frame.LocalWindowLaidOut
import dittocad.render.ReadbackImage
import dittocad.render.SurfaceAsked
import dittocad.render.startGpuAhead
import dittocad.ui.DesktopFiles
import dittocad.ui.DesktopGitBackend
import dittocad.ui.DittoScreen
import dittocad.ui.DrawingCommands
import dittocad.ui.EditWarmUp
import dittocad.ui.EngineThread
import dittocad.ui.FileForm
import dittocad.ui.FilePreferences
import dittocad.ui.FileRequest
import dittocad.ui.FileShelf
import dittocad.ui.InterfaceWarmUp
import dittocad.ui.ModelDrawing
import dittocad.ui.ModelSurface
import dittocad.ui.OrbitStarts
import dittocad.ui.PrintShelf
import dittocad.ui.ReportFolders
import dittocad.ui.Workspace
import dittocad.ui.caught
import dittocad.ui.desktopGitHub
import dittocad.ui.oncePictured
import dittocad.ui.runUntilOpened
import dittocad.ui.selectHoleWall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import toolkit.ui.host.AppWindowScope
import java.awt.AWTEvent
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.Transparency
import java.awt.event.ContainerEvent
import java.io.File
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
 * only once shown painted its first frame white under the interface. A
 * window made by a check is given it as it is made too ([checkWindow]). A see-through window keeps its own
 * ([takesBackground]).
 */
private fun darkWindows(background: java.awt.Color) = Toolkit.getDefaultToolkit().addAWTEventListener(
    { event ->
        val container = (event as? ContainerEvent)?.container
        val window = container?.let { SwingUtilities.getWindowAncestor(it) ?: it as? java.awt.Window }
        if (window != null && !window.isDisplayable && takesBackground(window.background, background)) {
            window.background = background
            (window as? RootPaneContainer)?.contentPane?.background = background
        }
    },
    AWTEvent.CONTAINER_EVENT_MASK,
)

/** Whether a window with the background [own] is given [app]'s: not one see-through, as the opening card is outside its round corners. */
internal fun takesBackground(own: java.awt.Color?, app: java.awt.Color): Boolean =
    own != app && (own == null || own.transparency == Transparency.OPAQUE)

/** The check [launch] asks for, run in place of the app: each ends the process. */
private fun runCheck(launch: Launch) {
    launch.thumbnail?.let(::writeThumbnail)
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
    // First of all: a new version's trial run ends here, and a start after an update waits for the run before it.
    NewVersions.OWN.start(args.toList())
    val launch = launched(args)
    startHome(launch)
    // The driver is set up for Direct3D while the app starts, not by the window's first frame on the window's thread.
    Direct3DStart.start()
    // So is wgpu: its library, its instance and the adapters it finds, ready for the GPU's context on the window.
    startGpuAhead(sharing = launch.sharesPictures)
    darkWindows(java.awt.Color(DarkColors.surface.toArgb()))
    if (launch.orbitCheck != null) System.setProperty("dittocad.frameStats", "true")
    runCheck(launch)
    launch.snapshot?.let { return writeSnapshots(it, launch.files) }
    // What the app writes to its error stream, and what its native libraries do, is kept from here on.
    val kept = appHome(launch.checking).also(::keepErrors)
    if (!launch.checking) AppDataLeftovers.clearAside()
    // A window thread held a second or more writes where every thread stands, so a freeze arrives with its cause.
    FreezeWatch(kept)
    // The pointer's moves and wheel turns reach the interface once a frame, whatever the mouse's polling rate.
    PointerPace.install()
    // The run of a check shows nothing on the screen: no opening card, and its window far off it.
    val card = if (launch.unseen) null else OpeningCard.show(dittoCard(), cardIcon(), OPENING_STEPS, kept.resolve(OPENING_TIMINGS))
    val engine = EngineThread()
    // The model drawn into pictures the host's interface shows, on the same GPU; or read back into the interface.
    val drawing = if (launch.readsBack) gpuDrawing() else sharedDrawing()
    logOrbitStarts(launch, kept, drawing)
    val program = DittoProgram(offScreen = launch.checking, restored = launch.recover?.let { Recovery.runOf(Path.of(it)) })
    val window = HostedWindow()
    val workspace =
        desktopWorkspace(kept, engine, drawing, reportsIn(kept, window), program)
    warmEditsOnceOpen(launch, workspace, OpenTimes(kept.resolve("open-times")))
    launch.recover?.let { Recovery.restore(workspace, Path.of(it), engine) }
    val recovery = Recovery(kept.resolve("recovery"))
    val hosted = launch.hostedFiles()
    val (warm, warmed) = if (hosted.isEmpty()) warmUpAndOpen(launch, workspace, engine) else null to {}
    card?.step(OPENING_WINDOW)
    // Whatever ends the window writes the documents and starts the app again on them; a fault its thread alone tells
    // leaves the window open, unless it is the composition's ([Recovery.recoverAfter]).
    val told = { fault: Throwable, ended: Boolean ->
        // Its window gone, the app never stays behind unseen: the next start offers the unsaved work kept as it was
        // edited only where this run no longer runs.
        if (ended) HangGuard.start("dittoCAD's recovery", RECOVERY_MOST_MILLIS)
        workspace.caught(fault)
        if (recovery.recoverAfter(workspace, fault, ended, ::relaunch)) exitProcess(0)
    }
    val failure = WindowFailure(ending = { recovery.keep(workspace, it) }, failed = { told(it, true) }, uncaught = { told(it, false) })
    runOnHost(program, workspace, window, hostArgs(launch) + hosted, failure) {
        Opened(workspace, drawing, card, warm, warmed, laidOut = LocalWindowLaidOut.current)
        launch.orbitCheck?.let { seconds -> OrbitCheck(workspace, drawing, seconds) }
    }
}

/** How long the documents may take to be written, and the app to start on them, once its window is gone. */
private const val RECOVERY_MOST_MILLIS = 120_000L

/** The host's own arguments for [launch]: a check runs where nobody sees it. */
private fun hostArgs(launch: Launch): List<String> = if (launch.orbitCheck != null) listOf(OFF_SCREEN_RUN) else emptyList()

// Keep a mixed launch in argument order, with all editors installed before the first file opens.
internal fun Launch.hostedFiles(): List<String> =
    if (files.any { File(it).extension.lowercase() !in FileForm.OPENED }) files.map { File(it).absolutePath } else emptyList()

/** The host's argument for a run where nobody sees it and it takes no input: on Windows a desktop of its own. */
internal const val OFF_SCREEN_RUN = "--off-screen"

/** `--orbit-check <seconds>`: the frames the view presents as it turns, in the host's window off every screen, which must
 * show the model at the end; ends the process. */
@Composable
private fun AppWindowScope.OrbitCheck(workspace: Workspace, drawing: ModelDrawing, seconds: Int) = LaunchedEffect(Unit) {
    val passed = runCatching {
        orbitCheck(workspace, seconds, window, surfaceCounts(drawing)) { (drawing as? ModelSurface)?.warmed ?: true }
        // Frames counted say nothing of what they show: the model must be in the window's own pixels.
        val shown = withContext(Dispatchers.IO) { middleColoured(windowPicture(window).getOrThrow()) }
        println("orbit check: ${"%.1f%%".format(shown * PERCENT)} of the window's middle coloured")
        check(shown >= SCREENSHOT_COVERED) { "the window does not show the model" }
    }.onFailure { System.err.println("orbit check failed: $it") }.isSuccess
    exitProcess(if (passed) 0 else 1)
}

/**
 * Records how long each file took to open, and makes the edits a user makes first ahead on a model of their own once
 * the first file shows, or at once where the app opens on its start page ([EditWarmUp]).
 */
private fun warmEditsOnceOpen(launch: Launch, workspace: Workspace, openTimes: OpenTimes) {
    workspace.opened = { time ->
        openTimes.record(time)
        workspace.oncePictured(EditWarmUp::start)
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
 * first pick composes is warmed a frame at a time ([warmUp], an [InterfaceWarmUp]) until a file opens; not at all where
 * there is none, as where a file named at launch has the engine and the window's thread to itself. Once the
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
        warmUp?.runUntilOpened(workspace) { withFrameNanos { } }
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
    val workspace = Workspace(
        documentFiles = DesktopFiles(),
        modelDrawing = { canvas, frame, _ -> model.draw(canvas, frame) },
        gitBackend = DesktopGitBackend(),
    )
    val parts = checkNotNull(workspace.files) { "The desktop opens files" }
    runBlocking { files.forEach { parts.perform(FileRequest.OpenAt(File(it).absolutePath)) } }
    parts.failure?.let { error(it) }
    return workspace
}

/** Renders the app's content off-screen at [width] by [height] pixels into a PNG file. */
fun writeSnapshot(workspace: Workspace, file: File, width: Int = 1440, height: Int = 900) {
    val scene = ImageComposeScene(width, height, Density(1f)) { DittoScreen(workspace) }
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

/** The window's workspace with what this machine offers it, serving MCP clients where the user turned that on. */
private fun desktopWorkspace(kept: Path, engine: EngineThread, drawing: ModelDrawing, reports: ReportFolders, program: DittoProgram) =
    Workspace(
        null,
        FilePreferences(kept.resolve("preferences.properties")),
        ThumbnailCachingFiles(DesktopFiles(turns = kept.resolve(PROJECT_TURNS))),
        engine,
        DesktopFileOpeners.here(),
        drawing,
        HidMotion.started(),
        McpServer(),
        reports,
        DesktopSlicers(),
        hostKeymap = program.settings.keymap,
        panelsBefore = program.panelsBefore,
        interfaceSettings = program.settings.interfaceSettings,
        sharedDocuments = { program.documents },
        gitBackend = DesktopGitBackend(),
        gitHub = gitHubSignIn()?.let { signIn -> desktopGitHub(signIn, kept) { Desktop.getDesktop().browse(it) } },
    ).also { it.mcp.resume() }

/** Where GitHub is signed in to, as this dittoCAD was built, or as it is started with; null where it was told nowhere. */
private fun gitHubSignIn(): String? = (
    System.getProperty(
        "dittocad.githubSignIn",
    ) ?: DittoProgram::class.java.getResource("/dittocad/github-sign-in.txt")?.readText()
    )?.trim()?.ifEmpty {
    null
}

/**
 * Each drag that turns or pans the view, how long its start took to show and what else was at work, in the log beside
 * the errors in [kept]: a person's drags, never a check's.
 */
private fun logOrbitStarts(launch: Launch, kept: Path, drawing: ModelDrawing) {
    if (!launch.checking) OrbitStarts.log = OrbitLog(kept, times = { (drawing as? ModelSurface)?.presentTimes })
}

/**
 * What dittoCAD was started with ([Launch]), the toolkit told it is dittoCAD (what it keeps for the person in ~/.dittocad,
 * its taskbar button its own). A check on the editor module host runs where nobody sees it and it takes no input: on
 * Windows a desktop of its own, where it starts again with all it was asked.
 */
private fun launched(args: Array<String>): Launch {
    // Before the host, which writes the program that opens a check's own desktop in the temporary folder.
    startTemporary()
    toolkit.files.Product.start(PROGRAM_ID, COMPANY)
    val launch = Launch.of(args).also { neverCollectOnASchedule() }
    if (launch.orbitCheck != null || launch.windowCheck) {
        toolkit.ui.host.PrivateDesktop.startThere(args)?.let { exitProcess(it) }
    }
    return launch
}

/** The file, in the app's own directory, whose lock keeps one window out of a project while another saves it; it holds nothing. */
private const val PROJECT_TURNS = "project-saves.lock"

/** The file the opening card keeps how long each step of the opening took in, in the app's own folder. */
private const val OPENING_TIMINGS = "opening-timings"

/** Whether the run shows nothing on the screen, not even the opening card: a check of a window off every screen. */
private val Launch.unseen: Boolean get() = orbitCheck != null

/** Whether the model is drawn into pictures the interface shows ([sharedDrawing]), as the app's window and its checks do. */
private val Launch.sharesPictures: Boolean
    get() = !readsBack && !mcpCheck && listOf(snapshot, thumbnail, gpuCheck, uiCheck).all { it == null }

/** Whether the app runs one of its checks, not for a person. */
internal val Launch.checking: Boolean get() = orbitCheck != null || windowCheck || uiCheck != null || mcpCheck || uiEdits.isNotEmpty()

/**
 * The folder the app keeps its errors, freezes, preferences, timings and reports in: the user's own `.dittocad`, except
 * for a check, whose run has one of its own ([checkHome]), so no automated run ever writes among the user's files (a
 * deploy's checks and a pace probe's runs filed reports, freezes and error logs in the reference, 2026-11-26).
 */
internal fun appHome(
    checking: Boolean,
    userHome: String = System.getProperty("user.home"),
    process: Long = ProcessHandle.current().pid(),
): Path = if (checking) checkHome(userHome, process) else Path.of(userHome, ".dittocad")

/** Bug reports kept in [kept], beside the error log, unless the user chose elsewhere, of what [window] shows. */
internal fun reportsIn(kept: Path, window: HostedWindow) =
    ReportFolders(kept.resolve(REPORTS).toString(), runningBuild(), kept.resolve(LOG), take = window::picture)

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

/** Whether the model is read back into the window: asked for, or on a system wgpu shares no pictures on (all but Windows). */
internal val Launch.readsBack: Boolean
    get() = gpuReadback || !System.getProperty("os.name").orEmpty().startsWith("Windows")

/**
 * Starts the app again on the documents [manifest] names ([Recovery]): the packed app as it was started, or the JVM with
 * the arguments it was given, where it runs from a build.
 */
private fun relaunch(manifest: Path) {
    val info = ProcessHandle.current().info()
    val command = info.command().orElse(null) ?: return
    val given = info.arguments().orElse(emptyArray()).toList()
    val packed = System.getProperty("jpackage.app-path") != null ||
        (command.endsWith(".exe", ignoreCase = true) && !command.endsWith("java.exe", ignoreCase = true))
    val args = if (packed) emptyList() else given
    ProcessBuilder(listOf(command) + args + listOf(Launch.RECOVER, manifest.toString())).inheritIO()
        // jpackage's Linux launcher marks its process, and one started with the mark takes its arguments for the JVM's.
        .apply { environment().remove("_JPACKAGE_LAUNCHER") }
        .start()
}
