package dittocad.render

import de.fabmax.kool.pipeline.backend.wgpu.WgpuReport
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
import dittocad.viewport.Smoothing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val BODIES = 12
private const val FRAMES = 40
private const val TURNS = 6

/**
 * What wgpu holds, as it counts it: told at all, and no more of anything after many frames of one model than after a
 * few; its own GPU memory as well, by memory type, which on a discrete GPU tells what of the process's memory wgpu took.
 */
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

    @Test
    fun framesOfOneModelLeaveWgpuHoldingNoMoreGpuMemory() {
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)
        val frame = ModelFrame(Scene(bodies), emptyList(), look, Framing(camera, 320, 200), Backdrop(BACKGROUND, null), emptyList())
        val view = OffscreenView()
        repeat(3) { view.drawOnly(frame) }
        val few = WgpuReport.memory()
        println("wgpu's own GPU memory after a few frames: ${wgpuMemorySaid()}")
        assertNull(wgpuLibraryDiffers(), "wgpu's library is built from this kool's patches")
        val told = few != null && few.types.sumOf { it.bytes } > 0 && few.encoders > 0
        assertTrue(told, "wgpu tells the GPU memory it holds: ${wgpuMemorySaid()}")
        val used = few.types.sumOf { it.used }
        val usedTold = used > 0 && few.types.all { it.used <= it.bytes }
        assertTrue(usedTold, "wgpu tells what of it its buffers and textures take: ${wgpuMemorySaid()}")
        repeat(FRAMES) { view.drawOnly(frame) }
        val more = WgpuReport.memory()!!
        println("wgpu's own GPU memory after $FRAMES more: ${wgpuMemorySaid()}")
        assertEquals(few.types.map { it.bytes }, more.types.map { it.bytes }, "frames of one model leave wgpu holding no more GPU memory")
    }

    @Test
    fun resizesAndSmoothingChangesLeaveWgpuHoldingNoMoreGpuMemory() {
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)
        val sizes = listOf(320 to 200, 640 to 400, 320 to 200)
        val view = OffscreenView()

        // Every smoothing at one size, then a larger, then the first again: what the first size holds must come back.
        fun cycle() {
            for (smoothing in Smoothing.entries) {
                for ((width, height) in sizes) {
                    val framing = Framing(camera, width, height)
                    val frame = ModelFrame(
                        Scene(bodies),
                        emptyList(),
                        look,
                        framing,
                        Backdrop(BACKGROUND, null),
                        emptyList(),
                        smoothing = smoothing,
                    )
                    repeat(2) { view.drawOnly(frame) }
                }
            }
        }
        // Two cycles to settle: in the second, wgpu's allocator may give back a block it took for the first size's
        // textures and take a larger one in its place (32 MB of the GPU's in 3 blocks, then 40 MB in 3, as much of
        // it used), and holds that from then on, ten cycles after.
        repeat(2) { cycle() }
        val settled = WgpuReport.memory()!!.types.map { it.bytes }
        val views = wgpuHeld()["texture views"]
        println("wgpu after two cycles: ${wgpuMemorySaid()} | ${wgpuHeldSaid()}")
        repeat(3) { cycle() }
        println("wgpu after three more: ${wgpuMemorySaid()} | ${wgpuHeldSaid()}")
        // No more, not the same: other views of the run may let go of theirs meanwhile.
        val viewsAfter = wgpuHeld()["texture views"] ?: 0
        assertTrue(viewsAfter <= (views ?: 0), "resizes and smoothing changes leave no texture view open: $views, then $viewsAfter")
        val after = WgpuReport.memory()!!.types.map { it.bytes }
        val grown = settled.zip(after).any { (before, now) -> now > before }
        assertTrue(
            after.size <= settled.size && !grown,
            "resizes and smoothing changes leave wgpu holding no more GPU memory: $settled, then $after",
        )
    }
}
