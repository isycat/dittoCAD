package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.lang.management.ManagementFactory
import java.lang.ref.WeakReference
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * A hidden layer shown and then gone keeps nothing of the scene it showed: the pass that finds the faces seen held the
 * layer's mesh, so its node and the scene it showed last, and with it a step mesh of a drag (the RC buggy's chamfer,
 * 2026-11-27).
 */
class HiddenLayerLetsGoTest {
    private fun frame(scene: Scene, layers: List<HiddenLayer>, camera: Camera) = ModelFrame(
        scene,
        emptyList(),
        Look(emptyList(), Rgb(14, 15, 18), 1.5),
        Framing(camera, WIDTH, HEIGHT),
        Backdrop(Rgb(30, 32, 36), null),
        layers,
    )

    private fun sceneOf(size: Double): Pair<Scene, BodyMesh> {
        val body = Solids.box(Vec3(size, size, size), "box").orThrow()
        val mesh = Tessellator(TOLERANCE).mesh(body).orThrow()
        return Scene(listOf(SceneBody("box", body, mesh, Rgb(150, 160, 175)))) to mesh
    }

    // Draws a scene of its own with a hidden layer on two of its faces: its mesh, held by nothing here.
    private fun shownWithLayer(view: OffscreenView, camera: Camera): WeakReference<BodyMesh> {
        val (scene, mesh) = sceneOf(FIRST)
        view.drawOnly(frame(scene, listOf(HiddenLayer(scene.faces.take(2), BLUE, 0.08f, 0.3f, 7f, 2f)), camera))
        return WeakReference(mesh)
    }

    @Test
    fun aHiddenLayerGoneHoldsNoMeshOfTheSceneItShowed() {
        val view = OffscreenView()
        val (second, _) = sceneOf(SECOND)
        val camera = Camera.framing(second.bodies.first().body.bounds)
        val held = shownWithLayer(view, camera)
        repeat(FRAMES) { view.drawOnly(frame(second, emptyList(), camera)) }
        repeat(COLLECTIONS) { ManagementFactory.getMemoryMXBean().gc() }
        assertNull(held.get(), "the mesh the hidden layer showed is held")
    }

    private companion object {
        const val WIDTH = 160
        const val HEIGHT = 120
        const val FIRST = 20.0
        const val SECOND = 21.0
        const val TOLERANCE = 0.05
        const val COLLECTIONS = 3
        const val FRAMES = 3
        const val BLUE = 0xff4c8dff.toInt()
    }
}
