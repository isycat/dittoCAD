package dittocad.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dittocad.ui.App
import dittocad.ui.frame
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/**
 * `shots`: pictures of the model as opened, framed whole and [CLOSE_UP] times as far off, at twice the window's density,
 * as a screen at 200% shows them, to compare a change before and after: in the folder `DITTOCAD_SHOTS` names, or the
 * temporary folder. Each waits [SHOT_FRAMES] frames for the model's picture, drawn off the window's thread.
 */
internal fun UiRun.shots(): String {
    val folder = File(System.getenv(SHOTS_FOLDER) ?: System.getProperty("java.io.tmpdir")).apply { mkdirs() }
    val big = step("a scene at twice the density") {
        ImageComposeScene(SHOT_WIDTH, SHOT_HEIGHT, Density(2f)) { App(workspace, PictureWindow, rememberAppIcon()) }
    }
    var time = 0L
    val taken = listOf("whole" to 1.0, "close" to CLOSE_UP).map { (what, factor) ->
        step("framing the model, $factor times as far off") {
            val view = workspace.front?.view ?: fail("$name: no part shown")
            view.frame()
            view.camera = view.camera.copy(distance = view.camera.distance * factor)
        }
        var image: Image? = null
        repeat(SHOT_FRAMES) {
            time += SHOT_FRAME_NANOS
            image = step("a frame at twice the density") { big.render(time) }
            Thread.sleep(SHOT_FRAME_NANOS / NANOS_PER_MILLI)
        }
        File(folder, "${File(name).nameWithoutExtension}-$what.png").also {
            it.writeBytes(checkNotNull(checkNotNull(image).encodeToData(EncodedImageFormat.PNG)).bytes)
        }
    }
    step("closing the scene at twice the density") { big.close() }
    return "pictured: ${taken.joinToString { it.path }}"
}

// The pictures' size, twice the check's window, and how near a close-up is, as a share of framed whole.
private const val SHOT_WIDTH = 2886
private const val SHOT_HEIGHT = 1800
private const val CLOSE_UP = 0.35
private const val SHOT_FRAMES = 40
private const val SHOT_FRAME_NANOS = 16_000_000L

// The environment variable naming the folder the pictures go in.
private const val SHOTS_FOLDER = "DITTOCAD_SHOTS"
