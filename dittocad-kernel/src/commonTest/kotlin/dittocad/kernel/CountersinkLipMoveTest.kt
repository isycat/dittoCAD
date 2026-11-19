package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A thin plate in front of a pocket, a hole bored back from it whose wall breaks through the pocket's ceiling at a
 * shallow lip, the lip rounded, and the hole countersunk from the plate's front down to its bore just where the plate
 * ends: Voron's MiniSB cowling has such holes. Where a lip's round runs out on the plate's back face, four faces meet
 * at one corner, the round touching the hole's wall there, and the countersink's rim crossing both. Moved, the plate's
 * back face parts that corner in two. Made thinner, the countersink and the round meet below the corner, where the
 * curve they meet along runs level with the plate's face: the face crosses it either side of the corner, and only the
 * crossing on the face's side of it is a corner of the solid. Made thicker, the countersink, which stays, would end
 * within the hole: the hole's wall comes through between it and the plate.
 */
class CountersinkLipMoveTest {
    /**
     * The plate [thick] thick, its hole bored from its back, the lips rounded, the hole bored on through a plate thicker
     * than the countersink is deep, and the countersink cut.
     */
    private fun plate(thick: Double = PLATE): Body {
        val block = box(10.0, 20.0, 35.0, at = Vec3(0.0, -10.0, -10.0), name = "block")
        val pocket = box(11.0 - thick, 16.0, CEILING + 8.0, at = Vec3(thick, -8.0, -8.0), name = "pocket")
        val bore = cylinder(HOLE, 11.0 - thick, Frame.fromZ(Vec3(thick, 0.0, AXIS), Vec3.X), "bore")
        val holed = Booleans.subtract(Booleans.subtract(block, pocket).orThrow(), bore).orThrow()
        val lips = holed.edges.filter { it.curve is Line && abs(it.midpoint.z - CEILING) < 1e-9 && abs(it.midpoint.y) < HOLE }
        check(lips.size == 2)
        val rounded = Blends.fillet(holed, lips, ROUND, "lip").orThrow().let { round ->
            val on = cylinder(HOLE, thick, Frame.fromZ(Vec3(0.0, 0.0, AXIS), Vec3.X), "on")
            if (thick <= PLATE) round else Booleans.subtract(round, on).orThrow()
        }
        // A 45° cone from radius 4.5 in front of the plate to the bore's radius at the plate's back, on into the hole.
        val path = listOf(Vec2(-1.0, 4.5), Vec2(0.5, 3.0), Vec2(0.5, 0.0), Vec2(-1.0, 0.0))
        val profile = Profile(ProfileLoop.Path(Vec2(-1.0, 0.0), path.map(Segment::LineTo)))
        val along = Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0))
        val sink = Solids.revolve(profile, Frame(Vec3(0.0, 0.0, AXIS), Vec3.X, Vec3.Z), along, 2 * PI, "sink").orThrow()
        return Booleans.subtract(rounded, sink).orThrow()
    }

    private fun backOf(body: Body): FaceName = body.faces.single { face ->
        (face.surface as? Plane)?.let { abs(it.frame.origin.x - PLATE) < 1e-9 && abs(abs(it.frame.z.x) - 1.0) < 1e-9 } == true
    }.name

    @Test
    fun theRoundsFootMeetsTheCountersinksRimAtACornerOfFour() {
        val body = plate()
        val cone = body.faces.single { it.surface is Cone }
        val corners = body.vertices.filter { vertex -> body.facesAt.getValue(vertex).let { it.size == 4 && cone in it } }
        assertEquals(2, corners.size, "a corner of four at each round's foot")
    }

    @Test
    fun thePlateMadeThinnerOrThickerIsThePlateMadeSo() {
        val body = plate()
        listOf(0.05, -0.05, 0.1, -0.1).forEach { by ->
            val moved = Shells.moveFace(body, backOf(body), by).orThrow()
            val made = plate(PLATE + by)
            assertNear(checkedProperties(made).volume, checkedProperties(moved).volume, 1e-9, "moved by $by:")
        }
    }

    private companion object {
        const val PLATE = 0.4
        const val HOLE = 3.1
        const val AXIS = 18.0
        const val CEILING = 15.2
        const val ROUND = 0.4
    }
}
