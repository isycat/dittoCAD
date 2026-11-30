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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WIDE = 240
private const val HIGH = 160
private const val MADE_SECONDS = 60L

/**
 * The window draws the frame made last while the one it asks for is made off its thread, and says which it drew: a
 * check that reads the picture once an edit is evaluated read the frame before the edit's, standing in, and a frame of
 * an empty view standing in drew nothing (the exe's ui-edit-check of 2026-11-30, "the assemblies are not drawn").
 */
class StandingInTest {
    private fun frameOf(scene: Scene, camera: Camera, owner: Any): ModelFrame = ModelFrame(
        scene,
        emptyList(),
        Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0),
        Framing(camera, WIDE, HIGH),
        Backdrop(BACKGROUND, null),
        emptyList(),
        Smoothing.OFF,
        owner,
    )

    private fun drawn(draw: (org.jetbrains.skia.Canvas) -> Unit) {
        val surface = Surface.makeRaster(ImageInfo(WIDE, HIGH, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        draw(surface.canvas)
    }

    @Test
    fun theWindowIsToldWhenTheImageDrawnStandsInForTheFrameAsked() {
        val owner = Any()
        val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
        val camera = Camera.framing(box.bounds)
        val view = ReadbackImage()
        // The view as it stood before an edit, empty, made and kept.
        view.imageOf(frameOf(Scene(emptyList()), camera, owner))
        // The edit's frame asked for: the empty one stands in while it is made.
        val edited = frameOf(Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138)))), camera, owner)
        val made = CountDownLatch(1)
        drawn { view.drawMade(it, edited) { made.countDown() } }
        assertTrue(view.standingIn, "the frame before the edit's stands in for it while it is made")
        assertTrue(made.await(MADE_SECONDS, TimeUnit.SECONDS), "the edit's frame is made")
        drawn { view.drawMade(it, edited) { } }
        assertFalse(view.standingIn, "once made, the edit's own frame is drawn")
    }
}
