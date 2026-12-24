package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A slot of two flat sides that meet in a floor line, each side's rim with the face the slot runs out through rounded:
 * the two fillets meet out past the floor line's end, where their contacts on that face cross, and cut each other from
 * there back to the floor. With one radius each, that is further out than either ball reaches by itself.
 */
class FilletsOfTwoRadiiAtASlotsEndTest {
    /**
     * A cone with a slot down its side, the slot's floor parallel to the cone's axis and running out through the cone: the
     * rims lie on the cone, and the fillets meet on it past the floor's end, further out than either ball reaches.
     */
    @Test
    fun twoRimsOfASlotDownAConeAreRoundedEachAtItsRadius() {
        val slotted = slottedCone()
        val rims = rimsOf(slotted)
        val made = Blends.filletEach(slotted, mapOf(rims[0] to NARROW, rims[1] to WIDE), "rounds").orThrow()
        val taken = slotted.properties.volume - checkedProperties(made).volume
        // A fillet on faces that turn by no less than a right angle takes less than its radius squared along its edge.
        val most = rims.zip(listOf(NARROW, WIDE)).sumOf { (rim, radius) -> radius * radius * rim.bounds.size.length }
        assertTrue(taken > 0.0 && taken < most, "takes $taken of at most $most")
    }

    private fun slottedCone(): Body {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(FOOT, 0.0), Vec2(HEAD, TALL), Vec2(0.0, TALL))
        val cone = Solids.revolve(Profile.polygon(outline), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "cone").orThrow()
        val open = (FOOT + REACH - FLOOR) * tan(HALF)
        // Drawn in the plane across the axis, x across and z along the frame's x and y.
        val wedge = listOf(Vec2(-open, FOOT + REACH), Vec2(0.0, FLOOR), Vec2(open, FOOT + REACH))
        val tool = Solids.extrude(Profile.polygon(wedge), Frame(Vec3(0.0, -REACH, 0.0), Vec3.Z, Vec3.X), TALL + 2 * REACH, "slot").orThrow()
        return Booleans.subtract(cone, tool).orThrow()
    }

    /** The slot's two rims on the cone: its edges between the cone and a side, the lower side's first. */
    private fun rimsOf(body: Body): List<Edge> = body.edges.filter { edge ->
        val faces = body.facesOn(edge)
        faces.any { it.surface is Cone } && faces.any { face -> (face.surface as? Plane)?.let { abs(it.frame.z.z) > HALF } == true }
    }.sortedBy { it.midpoint.z }.also { check(it.size == 2) { "the slot has ${it.size} rims on the cone" } }

    /**
     * A block with a slot along it, the rims on its end face rounded at one radius, the two fillets meeting below the
     * floor. One of them resized alone keeps the other at its radius, and the two go back together: laid one after the
     * other, the second would have to end on the first where neither is cut by the other yet.
     */
    @Test
    fun oneOfTwoFilletsThatMeetBelowTheFloorIsResizedAlone() {
        val half = (HIGH - DEEP) * tan(HALF)
        val outline = listOf(
            Vec2(0.0, 0.0),
            Vec2(WIDTH, 0.0),
            Vec2(WIDTH, HIGH),
            Vec2(WIDTH / 2 + half, HIGH),
            Vec2(WIDTH / 2, DEEP),
            Vec2(WIDTH / 2 - half, HIGH),
            Vec2(0.0, HIGH),
        )
        val block = Solids.extrude(Profile.polygon(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), LONG, "block").orThrow()
        val rims = listOf(-half, half).map { off ->
            block.edges.minBy { it.midpoint.distanceTo(Vec3(WIDTH / 2 + off / 2, (HIGH + DEEP) / 2, LONG)) }
        }
        val body = Blends.fillet(block, rims, WIDE, "rounds").orThrow()
        val first = body.faces.filter { it.surface is Cylinder }.minBy { it.bounds.minX }.name
        val made = Rounds.resize(body, setOf(first), NARROW, alone = true).orThrow()
        assertEquals(setOf(NARROW, WIDE), Rounds.of(made).map { round(it.radius) }.toSet())
        val together = Blends.filletEach(block, mapOf(rims[0] to NARROW, rims[1] to WIDE), "rounds").orThrow()
        assertEquals(together.properties.volume, checkedProperties(made).volume, NEAR, "as the two rounded together, each at its radius")
        assertEquals(together.faces.size, made.faces.size, "no face more than those have")
    }

    private fun round(radius: Double): Double = listOf(NARROW, WIDE).firstOrNull { abs(it - radius) <= NEAR } ?: radius

    private companion object {
        const val FOOT = 20.0
        const val HEAD = 10.0
        const val TALL = 20.0
        const val FLOOR = 14.0
        const val REACH = 10.0
        const val LONG = 60.0
        const val HALF = PI / 12
        const val NARROW = 0.3
        const val WIDE = 0.6
        const val WIDTH = 40.0
        const val HIGH = 20.0
        const val DEEP = 10.0
        const val NEAR = 1e-6
    }
}
