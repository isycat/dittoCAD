package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A plate's top dragged up carries the fillets round its holes' rims with it, unchanged but for where they are: each
 * step's mesh of each fillet is the one before it carried along, no point triangulated for it, meeting the faces beside
 * it through its edges' own points; once the drag is over, each is meshed from nothing again.
 */
class CarriedMeshTest {
    private val tessellator = Tessellator(CHORD)
    private val top = FaceName("plate.top")

    /** A plate with [HOLES] round holes through it, each rim on the top rounded. */
    private fun rimmed(): Body {
        val plate = (0 until HOLES).fold(box(100.0, 40.0, 10.0, name = "plate")) { body, i ->
            val frame = Frame.WORLD.copy(origin = Vec3(10.0 + 20.0 * i, 20.0, -1.0))
            Booleans.subtract(body, Solids.cylinder(3.0, 12.0, "hole$i", frame).orThrow()).orThrow()
        }
        val rims = plate.faces.single { it.name == top }.edges.filter { it.isClosed }
        return Blends.fillet(plate, rims, 1.0, "round").orThrow()
    }

    /**
     * A round boss whose side is drafted a degree in to its top, its top's rim rounded: raised, the top meets the side
     * further in and the round narrows, as a cast table's slot ends round do (Wabeco).
     */
    private fun boss(): Body {
        val top = 20.0 - 5.0 * tan(PI / 180)
        val path = listOf(Vec2(20.0, 0.0), Vec2(top, 5.0), Vec2(0.0, 5.0), Vec2(0.0, 0.0))
        val profile = Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path.map(Segment::LineTo)))
        val upright = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val boss = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), upright, 2 * PI, "boss").orThrow()
        val rim = topOf(boss).edges.filter { it.isClosed }
        return Blends.fillet(boss, rim, 1.0, "round").orThrow()
    }

    // The flat face highest up.
    private fun topOf(body: Body) =
        body.faces.filter { it.surface is Plane }.maxBy { face -> face.edges.maxOf { it.startVertex.position.z } }

    private fun fillets(mesh: BodyMesh): List<FaceMesh> = mesh.faces.filter { it.face.surface is Torus }

    private fun corners(mesh: FaceMesh) = mesh.triangles.toList().chunked(3).map { triangle -> triangle.map(mesh.positions::get) }

    /** Holds [mesh] to cover its face within the tolerance, winding about its outward normal, through its edges' points. */
    private fun assertCovers(mesh: FaceMesh, body: BodyMesh) {
        val name = mesh.face.name
        corners(mesh).forEach { (a, b, c) ->
            assertTrue(((b - a) cross (c - a)) dot mesh.face.normalAt((a + b + c) / 3.0) > 0.0, "each triangle of $name winds outward")
            val strays = listOf((a + b + c) / 3.0, (a + b) / 2.0, (b + c) / 2.0, (c + a) / 2.0).maxOf {
                abs(mesh.face.surface.signedDistance(it))
            }
            assertTrue(strays <= CHORD * ROOM, "a triangle of $name strays $strays")
        }
        mesh.face.edges.forEach { edge ->
            val line = body.edges.single { it.edge === edge }
            val off = line.points.maxOf { point -> mesh.positions.minOf { it.distanceTo(point) } }
            assertTrue(off <= Tolerance.DEFAULT.linear, "$name runs through its edges' own points, $off off")
        }
    }

    @Test
    fun theFilletsRoundATopDraggedUpAreCarriedWithItNotMeshedAgain() = assertCarried(rimmed(), top, HOLES)

    @Test
    fun theFilletRoundATopDraggedUpASlopingSideIsLaidOnItsNarrowerRoundNotMeshedAgain() = boss().let {
        assertCarried(it, topOf(it).name, 1)
    }

    /** Holds each step of [body]'s [top] dragged up to carry its fillets' meshes, and the drag once over to mesh them from nothing. */
    private fun assertCarried(body: Body, top: FaceName, count: Int) {
        // From a first step on: the edges a fillet is first made with are curves its moves make again as circles.
        var last = tessellator.mesh(Shells.moveFace(body, top, STEP).orThrow()).orThrow()
        (2..STEPS).forEach { step ->
            val moved = Shells.moveFace(body, top, STEP * step).orThrow()
            val before = last
            last = tessellator.mesh(moved, before, passing = true).orThrow()
            val carried = fillets(last)
            assertEquals(count, carried.size, "the fillets, step $step")
            carried.forEach { fillet ->
                assertTrue(fillet.passing, "${fillet.face.name} passes, step $step")
                val was = fillets(before).single { it.face.name == fillet.face.name }
                assertSame(was.triangles, fillet.triangles, "${fillet.face.name}'s triangles carried, none made, step $step")
                assertCovers(fillet, last)
            }
        }
        val end = Shells.moveFace(body, top, STEP * STEPS).orThrow()
        val rest = tessellator.mesh(end, last).orThrow()
        val fresh = tessellator.mesh(end).orThrow()
        fillets(fresh).forEach { assertCovers(it, fresh) }
        fillets(fresh).zip(fillets(rest)).forEach { (whole, made) ->
            assertFalse(made.passing, "${made.face.name} at rest once the drag is over")
            assertEquals(whole.positions, made.positions, "${made.face.name} meshed from nothing again")
        }
    }

    private companion object {
        const val CHORD = 0.01
        const val ROOM = 1.5
        const val HOLES = 3
        const val STEPS = 4
        const val STEP = 0.05
    }
}
