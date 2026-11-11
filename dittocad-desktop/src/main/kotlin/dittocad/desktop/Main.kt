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
import dittocad.ui.APP_NAME
import dittocad.ui.App
import dittocad.ui.DesktopFiles
import dittocad.ui.DittoColorScheme
import dittocad.ui.EngineThread
import dittocad.ui.FilePreferences
import dittocad.ui.FileRequest
import dittocad.ui.SampleModel
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.handleKey
import dittocad.ui.selectHoleWall
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Path
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * Opens the app in a window, its title bar the app's own on Windows, with the opening card showing what it is doing
 * until the window has drawn, and any file named after it, as a double click on one names it. With `--snapshot <png> [--select-hole] [--palette] [--card <png>]` it instead renders
 * the window's content, and the opening card's face, off-screen to images and exits, so they can be checked without a
 * screen.
 */
fun main(args: Array<String>) {
    val snapshot = args.indexOf("--snapshot").takeIf { it >= 0 }?.let { args[it + 1] }
    if (snapshot != null) {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(sample)
        if ("--select-hole" in args) selectHoleWall(sample)
        workspace.paletteOpen = "--palette" in args
        writeSnapshot(workspace, File(snapshot))
        args.indexOf("--card").takeIf { it >= 0 }?.let { File(args[it + 1]) }?.let { file ->
            check(ImageIO.write(dittoCard().image(cardIcon(), OPENING_MODEL, 0f), "png", file)) { "No PNG writer" }
        }
        return
    }
    val kept = Path.of(System.getProperty("user.home"), ".dittocad")
    val timings = kept.resolve("opening-timings")
    val card = OpeningCard.show(dittoCard(), cardIcon(), OPENING_STEPS, timings)
    // The window file dialogs are modal to, once it is open.
    var frame: java.awt.Window? = null
    val preferences = FilePreferences(kept.resolve("preferences.properties"))
    val engine = EngineThread()
    // Scenes are ordered for painting on a thread of their own, so a pick that adds a tool to the scene never waits.
    val ordering = EngineThread(engine = Executors.newSingleThreadExecutor { Thread(it, ORDERING).apply { isDaemon = true } })
    val first = Session(SampleModel.document(), SampleModel.TITLE, evaluations = engine)
    val workspace = Workspace(first, preferences, DesktopFiles { frame }, engine, ordering, WindowsFileOpeners.here())
    args.filterNot { it.startsWith("--") }.forEach { workspace.files?.request(FileRequest.OpenAt(File(it).absolutePath)) }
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
            App(workspace, titleBar, icon, quit = ::exitApplication)
        }
    }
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
private object PictureWindow : TitleBarWindow {
    override val isMaximized = false

    override fun minimize() = Unit

    override fun toggleMaximized() = Unit

    override fun close() = Unit
}

/** The name of the thread scenes are ordered for painting on. */
private const val ORDERING = "dittoCAD ordering"
