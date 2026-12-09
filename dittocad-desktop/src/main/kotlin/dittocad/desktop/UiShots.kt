package dittocad.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import dittocad.kernel.math.Vec3
import dittocad.ui.App
import dittocad.ui.frame
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File

/**
 * `shots`: pictures of the model as opened, framed whole and [CLOSE_UP] times as far off, the latter again with the
 * face in its middle picked, at twice the window's density,
 * as a screen at 200% shows them, to compare a change before and after: in the folder `DITTOCAD_SHOTS` names, or the
 * temporary folder. Each is the frame once the window has nothing left to draw, the model's picture drawn off the window's thread included.
 */
internal fun UiRun.shots(): String {
    val folder = File(System.getenv(SHOTS_FOLDER) ?: System.getProperty("java.io.tmpdir")).apply { mkdirs() }
    val big = step("a scene at twice the density") {
        ImageComposeScene(SHOT_WIDTH, SHOT_HEIGHT, Density(2f)) { App(workspace, PictureWindow, rememberAppIcon()) }
    }
    var time = 0L
    val shots = listOf(
        Shot("whole", 1.0),
        Shot("close", CLOSE_UP),
        Shot("picked", CLOSE_UP, picks = true),
        Shot("volume", CLOSE_UP, picks = true, whole = true),
        // The move handle on the volume in the middle, seen from either corner, where the order of its parts flips.
        Shot("move-ppp", CLOSE_UP, picks = true, whole = true, from = Vec3(1.0, 1.0, 1.0)),
        Shot("move-nnn", CLOSE_UP, picks = true, whole = true, from = Vec3(-1.0, -1.0, -1.0)),
    )
    val taken = shots.map { shot ->
        val (what, factor) = shot.name to shot.factor
        step("framing the model, $factor times as far off") {
            val view = workspace.front?.view ?: fail("$name: no part shown")
            view.select(dittocad.ui.Selection.Empty)
            // Bloom off where DITTOCAD_SHOTS_BLOOM says so, to picture a glow without it.
            if (System.getenv(SHOTS_BLOOM) == "off") view.bloom = false
            view.frame()
            shot.from?.let { view.camera = view.camera.turnedTo(it) }
            view.camera = view.camera.copy(distance = view.camera.distance * factor)
            // The face in the middle of the view picked, its sizes drawn on it.
            if (shot.picks) {
                val camera = view.camera
                val ray = camera.ray(SHOT_WIDTH / 4.0, SHOT_HEIGHT / 4.0, SHOT_WIDTH / 2, SHOT_HEIGHT / 2)
                val face = dittocad.viewport.Picking(view.drawing.scene).hitAt(ray)?.first
                face?.let {
                    view.select(
                        if (shot.whole) {
                            dittocad.ui.Selection.Body(
                                dittocad.model.document.BodyId(it.body),
                            )
                        } else {
                            dittocad.ui.Selection.Faces(listOf(it))
                        },
                    )
                }
            }
        }
        // Seen from a corner, the move handle open on what is picked.
        if (shot.from != null) step("opening Move") { workspace.runCommand(dittocad.ui.MoveCommands.MOVE) }
        // Frames until one shows all there is: nothing ran for it, no new picture of the model came, nothing to redraw.
        var image: Image? = null
        HangGuard.waitingFor({ "the shot $what drawn" }) {
            do {
                val made = stillness.picturesMade()
                time += SHOT_FRAME_NANOS
                image = step("a frame at twice the density") { big.render(time) }
                val ran = stillness.still()
            } while (ran || stillness.picturesMade() != made || step("the scene at twice the density") { big.hasInvalidations() })
        }
        File(folder, "${File(name).nameWithoutExtension}-$what.png").also {
            it.writeBytes(checkNotNull(checkNotNull(image).encodeToData(EncodedImageFormat.PNG)).bytes)
        }
    }
    step("closing the scene at twice the density") { big.close() }
    return "pictured: ${taken.joinToString { it.path }}"
}

/**
 * A picture [shots] takes: [factor] times as far off as framed whole, with the face in the middle picked where it
 * [picks], or its volume where [whole].
 */
private data class Shot(
    val name: String,
    val factor: Double,
    val picks: Boolean = false,
    val whole: Boolean = false,
    val from: Vec3? = null,
)

// The pictures' size, twice the check's window, and how near a close-up is, as a share of framed whole.
private const val SHOT_WIDTH = 2886
private const val SHOT_HEIGHT = 1800
private const val CLOSE_UP = 0.35
private const val SHOT_FRAME_NANOS = 16_000_000L

// The environment variable naming the folder the pictures go in.
private const val SHOTS_FOLDER = "DITTOCAD_SHOTS"
private const val SHOTS_BLOOM = "DITTOCAD_SHOTS_BLOOM"
