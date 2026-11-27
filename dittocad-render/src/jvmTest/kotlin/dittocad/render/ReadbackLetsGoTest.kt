package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pictures kept for the window to draw again hold their pixels, not the scenes they were drawn for: each held its
 * frame's scene, so the last few steps of a drag, their meshes with them (the RC buggy's chamfer, 2026-11-27).
 */
class ReadbackLetsGoTest {
    private val camera = Camera.framing(Solids.box(Vec3(30.0, 30.0, 30.0), "box").orThrow().bounds)

    // Draws a scene of a box of [size], its mesh held by nothing here.
    private fun drawn(image: ReadbackImage, size: Double): WeakReference<BodyMesh> {
        val body = Solids.box(Vec3(size, size, size), "box").orThrow()
        val mesh = Tessellator(TOLERANCE).mesh(body).orThrow()
        val scene = Scene(listOf(SceneBody("box", body, mesh, Rgb(150, 160, 175))))
        image.imageOf(
            ModelFrame(
                scene,
                emptyList(),
                Look(emptyList(), Rgb(14, 15, 18), 1.5),
                Framing(camera, WIDTH, HEIGHT),
                Backdrop(Rgb(30, 32, 36), null),
                emptyList(),
            ),
        )
        return WeakReference(mesh)
    }

    @Test
    fun thePicturesKeptHoldNoMeshOfTheFramesBeforeTheLast() {
        val image = ReadbackImage()
        val meshes = (1..FRAMES).map { drawn(image, BASE + it) }
        repeat(COLLECTIONS) { ManagementFactory.getMemoryMXBean().gc() }
        assertEquals(1, meshes.count { it.get() != null }, "meshes held by the pictures kept, the last frame's among them")
    }

    private companion object {
        const val WIDTH = 160
        const val HEIGHT = 120
        const val FRAMES = 4
        const val BASE = 20.0
        const val TOLERANCE = 0.05
        const val COLLECTIONS = 3
    }
}
