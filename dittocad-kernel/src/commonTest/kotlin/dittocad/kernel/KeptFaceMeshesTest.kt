package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A body an edit made anew is meshed as if from nothing, but a face the edit left as it was keeps its mesh: the same
 * points, made once. Pressing a cylinder's top meshes the top and the round wall it stretches, never the bottom.
 */
class KeptFaceMeshesTest {
    private val tessellator = Tessellator(0.01)

    @Test
    fun aFaceAnEditLeftAsItWasKeepsItsMeshAndTheRestAreMeshedAnew() {
        val round = Solids.cylinder(5.0, 10.0, "c", Frame.WORLD).orThrow()
        val before = tessellator.mesh(round).orThrow()
        val top = round.faces.maxBy { it.bounds.center.z }.name
        val bottom = round.faces.minBy { it.bounds.center.z }.name
        val pressed = Shells.moveFace(round, top, 2.0).orThrow()
        val kept = tessellator.mesh(pressed, before).orThrow()
        val fresh = tessellator.mesh(pressed).orThrow()
        assertEquals(fresh.faces.map { it.face.name }, kept.faces.map { it.face.name })
        fresh.faces.zip(kept.faces).forEach { (a, b) ->
            assertEquals(a.positions, b.positions, "${a.face.name} is meshed as from nothing")
            assertTrue(a.triangles.contentEquals(b.triangles), "${a.face.name}'s triangles")
            assertSame(pressed.faces.single { it.name == b.face.name }, b.face, "the new body's own face")
        }
        val keptBottom = kept.faces.single { it.face.name == bottom }.positions
        assertSame(before.faces.single { it.face.name == bottom }.positions, keptBottom, "kept, not made again")
        val madeTop = kept.faces.single { it.face.name == top }.positions
        assertTrue(madeTop !== before.faces.single { it.face.name == top }.positions, "the moved top is made again")
    }

    /**
     * A chamfer of one rim of a plate of holes, made larger, is meshed with the edges round the faces it changed divided
     * again and the rest divided as they were: every edge of the body was divided anew at each step of the edit, the most
     * of meshing a large part's chamfer after its faces' meshes were kept (MiniSB's cowling, 2026-11-21).
     */
    @Test
    fun anEditDividesTheEdgesOfTheFacesItChangedAndNotTheBodys() {
        val divided = listOf(HOLES, 2 * HOLES).map { holes ->
            val plate = (0 until holes).fold(box(holes * PITCH + 2.0, 20.0, 10.0)) { body, index ->
                val at = Vec3(5.0 + PITCH * index, 10.0, -10.0)
                Booleans.subtract(body, cylinder(3.0, 30.0, Frame(at, Vec3.X, Vec3.Y), "hole$index")).orThrow()
            }
            val rim = plate.edges.first { it.curve is Circle && it.startVertex.position.z > 5.0 }
            val chamfered = { size: Double -> Blends.chamfer(plate, listOf(rim), size, "c").orThrow() }
            val before = tessellator.mesh(chamfered(0.5)).orThrow()
            val larger = chamfered(0.7)
            val start = MeshWork.divided
            val kept = tessellator.mesh(larger, before).orThrow()
            val count = MeshWork.divided - start
            val fresh = tessellator.mesh(larger).orThrow()
            fresh.edges.zip(kept.edges).forEach { (a, b) -> assertEquals(a.points, b.points, "an edge is divided as from nothing") }
            assertEquals(fresh.faces.map { it.positions }, kept.faces.map { it.positions }, "the faces are meshed as from nothing")
            count to larger.edges.size
        }
        // The same few edges round the chamfer, however many holes the plate has.
        assertTrue(divided.all { (count, _) -> count <= MOST_DIVIDED } && divided[0].first == divided[1].first, "$divided")
    }

    private companion object {
        const val HOLES = 4
        const val PITCH = 8.0
        const val MOST_DIVIDED = 12
    }
}
