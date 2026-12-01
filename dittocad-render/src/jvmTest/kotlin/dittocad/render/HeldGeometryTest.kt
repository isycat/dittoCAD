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
import kotlin.test.assertTrue

/**
 * What the views hold in memory for the GPU is told by what holds it, and a drawn model's batch holds its corners only
 * on the GPU: once given, they are let go from memory, and the batch draws again without them.
 */
class HeldGeometryTest {
    @Test
    fun aDrawnModelsBatchLetsItsCornersGoOnceTheGpuHoldsThem() {
        val bodies = (0 until 6).map { index ->
            val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
            SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
        }
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)
        // Told apart from the views other tests left in this process, which may not be collected yet.
        val view = OffscreenView(heldAs = HELD_AS)
        val frame = ModelFrame(Scene(bodies), emptyList(), look, Framing(camera, 320, 200), Backdrop(BACKGROUND, null), emptyList())
        view.drawOnly(frame)
        val corners = bodies.sumOf { body -> body.mesh.faces.sumOf { it.positions.size.toLong() } }
        val held = HeldGeometry.held()
        println("held: $held")
        assertTrue(held.isNotEmpty(), "what the view holds is told: $held")
        val batch = held["$HELD_AS batch faces"] ?: 0L
        // Under a byte a corner, against the 32 bytes a corner (and its indices) took while held.
        assertTrue(batch < corners, "the batch holds $batch bytes in memory for its $corners corners")
        view.drawOnly(frame)
    }

    private companion object {
        const val HELD_AS = "held test"
    }
}
