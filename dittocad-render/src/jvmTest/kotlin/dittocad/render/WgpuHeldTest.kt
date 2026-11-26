package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val BODIES = 12
private const val FRAMES = 40
private const val TURNS = 6

/** What wgpu holds, as it counts it: told at all, and no more of anything after many frames of one model than after a few. */
class WgpuHeldTest {
    private val bodies = (0 until BODIES).map { index ->
        val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    @Test
    fun framesOfOneModelLeaveWgpuHoldingNoMore() {
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)
        val frame = ModelFrame(Scene(bodies), emptyList(), look, Framing(camera, 320, 200), Backdrop(BACKGROUND, null), emptyList())
        val view = OffscreenView()
        repeat(3) { view.drawOnly(frame) }
        val few = wgpuHeld()
        println("wgpu holds after a few frames: ${wgpuHeldSaid()}")
        assertTrue((few["buffers"] ?: 0) > 0, "wgpu tells the buffers it holds: $few")
        repeat(FRAMES) { view.drawOnly(frame) }
        println("wgpu holds after $FRAMES more: ${wgpuHeldSaid()}")
        assertEquals(few, wgpuHeld(), "frames of one model leave wgpu holding no more of anything")
    }

    @Test
    fun modelsDrawnInTurnLeaveWgpuHoldingNoMore() {
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)
        fun frame(drawn: List<SceneBody>) =
            ModelFrame(Scene(drawn), emptyList(), look, Framing(camera, 320, 200), Backdrop(BACKGROUND, null), emptyList())
        // Two models, each its own batches: drawing one after the other makes and lets go of the other's every time.
        val models = listOf(frame(bodies.take(BODIES / 2)), frame(bodies.drop(BODIES / 2)))
        val view = OffscreenView()
        fun turn() = models.forEach { model -> repeat(2) { view.drawOnly(model) } }
        repeat(2) { turn() }
        val settled = wgpuHeld()
        println("wgpu holds after two turns of two models: ${wgpuHeldSaid()}")
        repeat(TURNS) { turn() }
        println("wgpu holds after $TURNS more: ${wgpuHeldSaid()}")
        assertEquals(settled, wgpuHeld(), "models drawn in turn leave wgpu holding no more of anything")
    }
}
