package dittocad.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.isycat.compose.startup.OpeningCard
import com.isycat.compose.ui.TitleBarWindow
import com.isycat.compose.ui.WindowsTitleBar
import com.isycat.compose.ui.rememberTitleBarWindow
import com.isycat.compose.ui.rememberWindowStateIn
import dittocad.render.ReadbackImage
import dittocad.ui.APP_NAME
import dittocad.ui.App
import dittocad.ui.DesktopFiles
import dittocad.ui.DittoColorScheme
import dittocad.ui.EngineThread
import dittocad.ui.FilePreferences
import dittocad.ui.FileRequest
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.handleKey
import dittocad.ui.selectHoleWall
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Path
import javax.imageio.ImageIO

/**
 * Opens the app in a window on the start page, its title bar the app's own on Windows, with the opening card showing
 * what it is doing until the window has drawn, and opens each file named after it, as a double click on one names it.
 * With `--snapshot <png> [--select-hole] [--palette] [--card <png>]` it instead opens the files named, renders the
 * window's content, and the opening card's face, off-screen to images and exits, so they can be checked without a
 * screen ([Launch]).
 */
fun main(args: Array<String>) {
    val launch = Launch.of(args)
    if (launch.orbitCheck != null) System.setProperty("dittocad.frameStats", "true")
    launch.gpuCheck?.let { gpuCheck(it, launch.files) }
    launch.uiCheck?.let { uiCheck(it, launch.files) }
    if (launch.windowCheck) windowCheck(launch.files)
    launch.snapshot?.let { return writeSnapshots(it, launch.files) }
    val kept = Path.of(System.getProperty("user.home"), ".dittocad")
    val timings = kept.resolve("opening-timings")
    val card = OpeningCard.show(dittoCard(), cardIcon(), OPENING_STEPS, timings)
    // The window file dialogs are modal to, once it is open.
    var frame: java.awt.Window? = null
    val preferences = FilePreferences(kept.resolve("preferences.properties"))
    val engine = EngineThread()
    val drawing = if (launch.gpuReadback) gpuDrawing() else surfaceDrawing { frame }
    val workspace = Workspace(null, preferences, DesktopFiles { frame }, engine, WindowsFileOpeners.here(), drawing)
    launch.files.forEach { workspace.files?.request(FileRequest.OpenAt(File(it).absolutePath)) }
    card.step(OPENING_WINDOW)
    application {
        // Where the window was left last time, or centred the first time.
        val state = rememberWindowStateIn(kept.resolve("window"), DpSize(1440.dp, 900.dp))
        val icon = rememberAppIcon()
        // Closing the window asks first when a part has changes not saved.
        val close = { if (workspace.documents.none(Session::dirty)) exitApplication() else workspace.quitting = true }
        // Keys nothing in the window took, should the keyboard rest outside its content, still reach the keymap.
        val keys = { event: KeyEvent -> handleKey(workspace, event) }
        Window(onCloseRequest = close, title = APP_NAME, icon = icon, state = state, onKeyEvent = keys) {
            SideEffect { frame = window }
            val titleBar = rememberTitleBarWindow(state, close, background = DittoColorScheme.background)
            LaunchedEffect(Unit) {
                WindowsTitleBar.setDarkMode(window, enabled = true)
                // The first frame has drawn by the time the second one starts.
                repeat(2) { withFrameNanos { } }
                card.close()
            }
            launch.orbitCheck?.let { seconds ->
                LaunchedEffect(Unit) {
                    orbitCheck(workspace, seconds, window)
                    exitApplication()
                }
            }
            App(workspace, titleBar, icon, quit = ::exitApplication)
        }
    }
}

/** How long the orbit check waits for the file to open and be evaluated before it turns the view. */
private const val ORBIT_SETTLE_MILLIS = 4000L

/** How far the orbit check turns the view each window frame, in radians. */
private const val ORBIT_STEP = 0.01

/**
 * Turns the view of [workspace]'s front part a step every window frame, for [seconds] seconds with [window] as it
 * opened, as long again with it filling the screen, and as long again with it put back, and prints how many window
 * frames each was; the frames the GPU showed are printed each second (dittocad.frameStats).
 */
private suspend fun orbitCheck(workspace: Workspace, seconds: Int, window: java.awt.Frame) {
    kotlinx.coroutines.delay(ORBIT_SETTLE_MILLIS)
    val session = checkNotNull(workspace.front) { "--orbit-check needs a file to open" }
    listOf(
        "as opened" to java.awt.Frame.NORMAL,
        "filling the screen" to java.awt.Frame.MAXIMIZED_BOTH,
        "put back" to java.awt.Frame.NORMAL,
    ).forEach { (name, state) ->
        window.extendedState = state
        val start = System.nanoTime()
        var frames = 0
        while (System.nanoTime() - start < seconds * NANOS_IN_SECOND) {
            withFrameNanos { session.view.camera = session.view.camera.orbited(ORBIT_STEP, 0.0) }
            frames++
        }
        println(
            "orbit check, $name (${window.width} x ${window.height}): $frames window frames in $seconds s, ${frames / seconds} a second",
        )
    }
}

private const val NANOS_IN_SECOND = 1_000_000_000L

/** Opens [files] in a workspace of their own, the last in front, and draws what [snapshot] asks for. */
private fun writeSnapshots(snapshot: Launch.Snapshot, files: List<String>) {
    val workspace = openedWorkspace(files)
    if (snapshot.selectHole) selectHoleWall(checkNotNull(workspace.front) { "--select-hole needs a file to open" })
    workspace.paletteOpen = snapshot.palette
    writeSnapshot(workspace, File(snapshot.picture))
    snapshot.card?.let { card ->
        check(ImageIO.write(dittoCard().image(cardIcon(), OPENING_WORKSPACE, 0f), "png", File(card))) { "No PNG writer" }
    }
}

/** A workspace with [files] opened, in order, the last in front; the start page alone when none is named. */
fun openedWorkspace(files: List<String>): Workspace {
    // The model is drawn by the GPU as each frame of the picture is, on the calling thread.
    val model = ReadbackImage()
    val workspace = Workspace(documentFiles = DesktopFiles { null }, modelDrawing = { canvas, frame, _ -> model.draw(canvas, frame) })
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
