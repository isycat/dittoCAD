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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WIDTH = 320
private const val HEIGHT = 200

/** Frames drawn in all, a surface refusing its texture at the start of every third. */
private const val FRAMES = 30
private const val REFUSED_EVERY = 3

/**
 * A frame whose surface gives no texture to draw it into is left undrawn, and the frames after it are drawn as ever.
 * A window's surface gives none while it is out of date, as it is whenever its window changes size between the
 * surface's being configured and the frame's being drawn, on Vulkan most of all; the renderer drew such a frame into
 * the texture it had not been given, and the GPU's library ended the process. Nothing the GPU is
 * asked for in such a frame, or after it, is refused.
 */
class NoTextureFrameTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val camera = Camera.framing(box.bounds)
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(i: Int) = ModelFrame(
        scene,
        emptyList(),
        look,
        Framing(camera.orbited(0.02 * i, 0.0), WIDTH, HEIGHT),
        Backdrop(BACKGROUND, null),
        emptyList(),
        Smoothing.entries[i % Smoothing.entries.size],
    )

    @Test
    fun aFrameItsSurfaceGivesNoTextureForIsLeftUndrawnAndTheNextIsDrawn() {
        val view = OffscreenView()
        view.drawOnly(frame(0))
        val window = Offscreen.window.window
        val (refusedBefore, _) = view.gpuRefusals
        val skippedBefore = view.framesSkipped
        var skipped = 0
        repeat(FRAMES) {
            val refuse = it % REFUSED_EVERY == 0
            // Twice: the surface is asked again once it is configured anew, and gives none then either.
            if (refuse) window.refuseTextures(2)
            view.drawAsSized(frame(it))
            if (refuse) {
                skipped++
                assertFalse(view.presentedLast, "frame $it, given no texture, is not presented")
            } else {
                assertTrue(view.presentedLast, "frame $it, after one given no texture, is drawn and presented")
            }
        }
        assertEquals(skipped, view.framesSkipped - skippedBefore, "each frame given no texture is left undrawn, and no other")
        val (refused, last) = view.gpuRefusals
        assertEquals(refusedBefore, refused, "the GPU refuses nothing: $last")
    }

    @Test
    fun aSurfaceThatGivesItsTextureWhenAskedAgainIsDrawn() {
        val view = OffscreenView()
        view.drawOnly(frame(0))
        val skippedBefore = view.framesSkipped
        // Once: out of date when first asked, and good once configured for the size it has by then.
        Offscreen.window.window.refuseTextures(1)
        view.drawAsSized(frame(1))
        assertTrue(view.presentedLast, "the frame is drawn into the texture given the second time")
        assertEquals(skippedBefore, view.framesSkipped, "no frame is left undrawn")
    }
}
