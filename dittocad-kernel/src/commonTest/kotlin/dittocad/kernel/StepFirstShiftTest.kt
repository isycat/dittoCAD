package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A flat face shifted along its normal: stepped onto its walls where no blend lies beside it, a blend beside it kept. */
class StepFirstShiftTest {
    private val front = FaceName("block.side0")

    private fun shifted(body: Body, distance: Double): Body {
        val face = assertNotNull(body.faceCalled(front))
        val normal = face.normalAt(face.edges.first().midpoint)
        return Shells.shiftFace(body, front, normal * distance).orThrow()
    }

    @Test
    fun aFaceBetweenLeaningWallsFollowsThem() {
        // A trapezoid 20 wide at the front (y = 0) and 40 wide at the back (y = 10), 5 high: its width at y is 20 + 2 y.
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(30.0, 10.0), Vec2(-10.0, 10.0)))
        val original = Solids.extrude(outline, Frame.WORLD, 5.0, "block").orThrow()
        val before = checkedProperties(original).volume
        for (distance in listOf(-0.5, 0.5)) {
            val moved = shifted(original, distance)
            // The front goes to y = -distance: the strip between has the mean width 20 - distance.
            val strip = 5.0 * distance * (20.0 - distance)
            assertNear(before + strip, checkedProperties(moved).volume, 1e-6, "volume at $distance")
            assertEquals(original.faces.size, moved.faces.size)
            assertTrue(BodyCheck.soundSince(moved, listOf(original), Tolerance.DEFAULT), "sound at $distance")
        }
    }

    @Test
    fun aFilletBesideTheFaceGoesWithIt() {
        val box = Solids.box(Vec3(6.0, 6.0, 6.0), "block").orThrow()
        val edge = Blends.edgesBetween(box, front, FaceName("block.side1"))
        val original = Blends.fillet(box, edge, 1.0, "rim").orThrow()
        val moved = shifted(original, -0.5)
        // The whole 6 by 6 section goes back by 0.5, the fillet with it: a step would leave the fillet and take 15.
        assertNear(18.0, checkedProperties(original).volume - checkedProperties(moved).volume, 1e-6, "volume")
        assertEquals(original.faces.size, moved.faces.size)
        assertEquals(1, moved.faces.count { it.surface is Cylinder })
    }
}
