package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.MeshWork
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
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

    /**
     * The round wall of a round plate of holes moved out divides again only the edges the move made anew: the rim's box
     * holds every hole, so each hole's edge had the rim among the edges near it, and with the rim moved every edge of the
     * plate was divided again and each hole's points measured against the rim, at each step of the move (Wabeco's round
     * plate, 2026-11-25). Counted in edges divided and gaps measured, the same however many holes.
     */
    @Test
    fun movingARoundPlatesWallDividesOnlyTheEdgesItMadeAnewHoweverManyHoles() {
        val work = listOf(HOLES * HOLES, 4 * HOLES * HOLES).map { holes ->
            val side = sqrt(holes.toDouble()).toInt()
            val plate = Solids.extrude(
                Profile(
                    ProfileLoop.Round(Vec2(0.0, 0.0), PLATE),
                    (0 until holes).map {
                        ProfileLoop.Round(
                            Vec2(
                                -HOLE_SPAN / 2 + (it % side) * HOLE_SPAN / side,
                                -HOLE_SPAN / 2 + (it / side) * HOLE_SPAN / side,
                            ),
                            1.0,
                        )
                    },
                ),
                Frame.WORLD,
                10.0,
                "plate",
            ).orThrow()
            val wall = plate.faces.first { (it.surface as? Cylinder)?.radius == PLATE }.name
            val before = tessellator.mesh(Shells.moveFace(plate, wall, 0.1).orThrow()).orThrow()
            val moved = Shells.moveFace(plate, wall, 0.2).orThrow()
            val divided = MeshWork.divided
            val gaps = MeshWork.gaps
            val kept = tessellator.mesh(moved, before).orThrow()
            val work = (MeshWork.divided - divided) to (MeshWork.gaps - gaps)
            val fresh = tessellator.mesh(moved).orThrow()
            fresh.edges.zip(kept.edges).forEach { (a, b) -> assertEquals(a.points, b.points, "an edge is divided as from nothing") }
            assertEquals(fresh.faces.map { it.positions }, kept.faces.map { it.positions }, "the faces are meshed as from nothing")
            val made = moved.edges.count { edge -> before.edges.none { it.edge === edge } }
            assertEquals(made.toLong(), work.first, "only the edges the move made anew divided, with $holes holes")
            work
        }
        assertEquals(work[0], work[1], "the same work however many holes: $work")
    }

    private companion object {
        const val PLATE = 90.0
        const val HOLE_SPAN = 100.0
        const val HOLES = 4
        const val PITCH = 8.0
        const val MOST_DIVIDED = 12
    }
}
