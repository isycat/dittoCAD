package dittocad.app

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.isycat.compose.ui.WindowsTitleBar
import com.isycat.compose.ui.rememberTitleBarWindow
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Opens the app in a window, its title bar the app's own on Windows. With `--snapshot <png> [--select-hole]
 * [--command-box]` it instead renders the window's content off-screen to an image and exits, so the interface can be
 * checked without a screen.
 */
fun main(args: Array<String>) {
    val session = Session(SampleModel.document(), SampleModel.TITLE)
    val snapshot = args.indexOf("--snapshot").takeIf { it >= 0 }?.let { args[it + 1] }
    if (snapshot != null) {
        if ("--select-hole" in args) selectHoleWall(session)
        session.commandBoxOpen = "--command-box" in args
        writeSnapshot(session, File(snapshot))
        return
    }
    application {
        val state = rememberWindowState(width = 1440.dp, height = 900.dp)
        // Key presses reach the keymap here before anything focused, so shortcuts work wherever focus is.
        Window(onCloseRequest = ::exitApplication, title = APP_NAME, state = state, onPreviewKeyEvent = { handleKey(session, it) }) {
            val titleBar = rememberTitleBarWindow(state, ::exitApplication, background = Theme.panel)
            LaunchedEffect(Unit) { WindowsTitleBar.setDarkMode(window, enabled = true) }
            App(session, titleBar)
        }
    }
}

/** Selects the wall the through hole leaves in the plate, as a user clicking it would. */
fun selectHoleWall(session: Session) =
    session.select(session.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F3.side0") })

/** Renders the app's content off-screen at [width] by [height] pixels into a PNG file. */
fun writeSnapshot(session: Session, file: File, width: Int = 1440, height: Int = 900) {
    val scene = ImageComposeScene(width, height, Density(1f)) { App(session) }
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
