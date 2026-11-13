package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 640
private const val HEIGHT = 400

/** Frames drawn with the GPU asked to time them. */
private const val FRAMES = 60

/**
 * Asking the GPU to time a view's passes never makes the render thread wait for it, and leaves the GPU able to finish
 * its work. Reading the timestamps polled the device until it was idle on every frame, and wgpu-native 25 on Windows
 * never finishes a submission that writes timestamps: the app's render thread stopped for good, and a frame read back
 * afterwards ended the process (2026-11-13). Timestamps are read without waiting, and not asked for on the desktop.
 */
class GpuTimeTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val camera = Camera.framing(box.bounds)

    private fun frame(i: Int) =
        ModelFrame(scene, emptyList(), look, Framing(camera.orbited(0.02 * i, 0.0), WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    @Test
    fun framesTheGpuIsAskedToTimeNeverWaitAndLeaveItAbleToFinish() {
        val view = OffscreenView()
        view.drawOnly(frame(0))
        view.profileGpu()
        val waited = view.waitingMaps
        repeat(FRAMES) { view.drawOnly(frame(it)) }
        assertEquals(waited, view.waitingMaps, "drawing $FRAMES frames with timing asked for waited for the GPU")

        // A frame read back waits for the GPU to finish everything before it: the process ends here where it cannot.
        val pixels = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
        view.draw(frame(0), checkNotNull(pixels.peekPixels()).addr, pixels.rowBytes)
        val bytes = checkNotNull(pixels.readPixels())
        assertTrue((0 until WIDTH * HEIGHT).map { bytes[4 * it] }.toSet().size > 1, "the frame read back shows the box")
    }
}
