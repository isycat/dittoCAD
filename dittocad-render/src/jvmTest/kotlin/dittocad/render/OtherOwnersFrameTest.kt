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
import dittocad.viewport.Smoothing
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 240
private const val HEIGHT = 160
private const val WAIT_SECONDS = 60L

/**
 * One document's model is never shown in another's place (report 387: the tab of a file just opened drew the model of the
 * file opened before it, until its own first frame was made). The frame made last stands in for the next only where
 * both are views of the same thing.
 */
class OtherOwnersFrameTest {
    private fun frameOf(name: String, size: Vec3, owner: Any): ModelFrame {
        val box = Solids.box(size, name).orThrow()
        val scene = Scene(listOf(SceneBody(name, box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
        val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
        return ModelFrame(
            scene,
            emptyList(),
            look,
            Framing(Camera.framing(box.bounds), WIDTH, HEIGHT),
            Backdrop(BACKGROUND, null),
            emptyList(),
            Smoothing.OFF,
            owner,
        )
    }

    /** What [draw] draws on a canvas cleared to black: how many of its pixels are no longer black. */
    private fun drawnPixels(draw: (org.jetbrains.skia.Canvas) -> Unit): Int {
        val surface = Surface.makeRaster(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        surface.canvas.clear(0xff000000.toInt())
        draw(surface.canvas)
        val bytes = checkNotNull(surface.makeImageSnapshot().peekPixels()).buffer.bytes
        return (0 until WIDTH * HEIGHT).count {
            bytes[4 * it] != 0.toByte() || bytes[4 * it + 1] != 0.toByte() ||
                bytes[4 * it + 2] != 0.toByte()
        }
    }

    @Test
    fun theFrameMadeLastStandsInOnlyForFramesOfItsOwnOwner() {
        val (first, second) = Any() to Any()
        val view = ReadbackImage()
        val shown = frameOf("first", Vec3(60.0, 40.0, 20.0), first)
        view.imageOf(shown)
        // The same view turned: the frame made last is drawn while the next is made.
        val turned =
            ModelFrame(
                shown.scene,
                emptyList(),
                shown.look,
                Framing(shown.framing.camera.orbited(0.2, 0.0), WIDTH, HEIGHT),
                shown.backdrop,
                emptyList(),
                Smoothing.OFF,
                first,
            )
        assertTrue(drawnPixels { view.drawMade(it, turned) { } } > 0, "the same view's last frame stands in for its next")
        // Another view: nothing of the first's is drawn for it.
        val other = frameOf("second", Vec3(20.0, 20.0, 80.0), second)
        val made = CountDownLatch(1)
        assertEquals(
            0,
            drawnPixels {
                view.drawMade(it, other) { made.countDown() }
            },
            "pixels of the first view's frame drawn for the second's",
        )
        assertTrue(made.await(WAIT_SECONDS, TimeUnit.SECONDS), "the second view's frame is made")
        assertTrue(drawnPixels { view.drawMade(it, other) { } } > 0, "the second view's own frame is drawn once it is made")
    }
}
