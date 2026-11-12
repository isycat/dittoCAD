package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 320
private const val HEIGHT = 200

/** How long a frame made off the window's thread is waited for before the test fails rather than hangs. */
private const val WAIT_SECONDS = 60L

/**
 * How many frames the GPU makes as the window draws: one for each change of what is shown, and none while the window
 * draws again with nothing changed, although the window makes its grid anew for every one of its frames.
 */
class FramePacingTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box", Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 209, 238))))
    private val camera = Camera.framing(box.bounds)
    private val plain = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val lines = listOf(GridLine(Vec3(-50.0, 0.0, 0.0), Vec3(50.0, 0.0, 0.0), -1))
    private val canvas = Surface.makeRaster(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.PREMUL)).canvas
    private val view = ReadbackImage()
    private val made = Semaphore(0)

    /** A window frame's model frame: its grid another object every time, as the window makes it. */
    private fun frame(camera: Camera, look: Look) = ModelFrame(
        scene,
        emptyList(),
        look,
        Framing(camera, WIDTH, HEIGHT),
        Backdrop(BACKGROUND, GridLines(lines, Vec3.ZERO, 100.0, 1f)),
        emptyList(),
    )

    /**
     * The window draws [frame]; returns how many frames it asked the GPU for, which is counted as it asks. Where one is
     * expected it is waited for, and must be the one frame made.
     */
    private fun windowDraws(frame: ModelFrame, expectsOne: Boolean): Int {
        val (asked, frames) = view.asked to view.frames
        view.drawMade(canvas, frame) { made.release() }
        if (expectsOne) {
            assertTrue(made.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS), "no frame was made in $WAIT_SECONDS s")
            assertEquals(1, view.frames - frames, "frames the GPU made")
        }
        return view.asked - asked
    }

    @Test
    fun oneFrameIsMadeForEachChangeAndNoneWhenNothingChanged() {
        assertEquals(1, windowDraws(frame(camera, plain), expectsOne = true), "the first window frame")
        repeat(5) { assertEquals(0, windowDraws(frame(camera, plain), expectsOne = false), "a window frame of the same view") }

        val turned = camera.orbited(0.1, 0.0)
        assertEquals(1, windowDraws(frame(turned, plain), expectsOne = true), "the camera turned")
        assertEquals(0, windowDraws(frame(turned, plain), expectsOne = false), "the turned view again")

        val lit = Look(List(scene.faces.size + 1) { if (it == 1) Mark(Rgb(80, 140, 230), 0.4) else null }, Rgb(14, 15, 18), 1.0)
        assertEquals(1, windowDraws(frame(turned, lit), expectsOne = true), "a face lit")
        assertEquals(0, windowDraws(frame(turned, lit), expectsOne = false), "the lit view again")
        assertEquals(3, view.frames, "frames the GPU made in all: one for each change")
    }
}
