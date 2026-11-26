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

/** What the views hold in memory for the GPU is told by what holds it: a drawn model's batch, at least its corners' bytes. */
class HeldGeometryTest {
    @Test
    fun aDrawnModelsBatchIsToldWithItsBytes() {
        val bodies = (0 until 6).map { index ->
            val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
            SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
        }
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
        val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)
        val view = OffscreenView()
        view.drawOnly(ModelFrame(Scene(bodies), emptyList(), look, Framing(camera, 320, 200), Backdrop(BACKGROUND, null), emptyList()))
        val corners = bodies.sumOf { body -> body.mesh.faces.sumOf { it.positions.size.toLong() } }
        val held = HeldGeometry.held()
        println("held: $held")
        val batch = held["off-screen batch faces"] ?: 0L
        assertTrue(batch >= corners * FACE_CORNER_BYTES, "the batch's faces are told, $batch bytes for $corners corners")
    }

    private companion object {
        /** A corner's place, normal, face and slot, as floats. */
        const val FACE_CORNER_BYTES = 32L
    }
}
