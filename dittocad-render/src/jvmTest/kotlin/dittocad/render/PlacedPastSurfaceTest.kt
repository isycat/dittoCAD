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
import kotlin.test.assertTrue

private const val WIDTH = 320
private const val HEIGHT = 200

/** Far more than the surface has, each way. */
private const val PAST = 5000

/**
 * A view placed past its surface is drawn within it. A window's view is placed where the window's layout has it, and
 * for a frame after the window changes size that can reach past what the surface holds; the GPU refuses such a
 * viewport, and wgpu ends the process on any refusal (the orbit check's crash at dev 9824daf3, "In a set_viewport
 * command", as the window was made the size of the screen).
 */
class PlacedPastSurfaceTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)
    private val frame =
        ModelFrame(scene, emptyList(), look, Framing(Camera.framing(box.bounds), WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    @Test
    fun aViewPlacedPastItsSurfaceIsStillDrawn() {
        val view = OffscreenView()
        val pixels = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
        val into = checkNotNull(pixels.peekPixels()).addr
        view.draw(frame, into, pixels.rowBytes)
        listOf(ModelPlace(0, 0, PAST, PAST), ModelPlace(WIDTH / 2, HEIGHT / 2, PAST, PAST), ModelPlace(PAST, PAST, WIDTH, HEIGHT)).forEach {
            view.place(it)
            // The process ends here where the viewport is given to the GPU as it is.
            view.draw(frame, into, pixels.rowBytes)
        }
        view.place(null)
        view.draw(frame, into, pixels.rowBytes)
        val bytes = checkNotNull(pixels.readPixels())
        val colours = (0 until WIDTH * HEIGHT).map {
            (bytes[4 * it].toInt() and 0xff) or (bytes[4 * it + 1].toInt() and 0xff shl 8)
        }.toSet()
        assertTrue(colours.size > 2, "placed over all of its surface again, the view shows the box")
    }
}
