package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Arranged
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A flat face moved by arranging its walls afresh where it lands, with no corner solved. */
class ArrangedTest {
    private val top = FaceName("block.top")

    @Test
    fun aTopPushedInBetweenStraightWallsTakesItsAreaTimesTheDistance() {
        val block = Solids.box(Vec3(10.0, 6.0, 4.0), "block").orThrow()
        val moved = assertNotNull(Arranged.movedOrNull(block, top, -0.5, Tolerance.DEFAULT))
        assertNear(10.0 * 6.0 * 3.5, checkedProperties(moved).volume, 1e-6, "volume")
        assertEquals(block.faces.size, moved.faces.size)
        assertTrue(BodyCheck.soundSince(moved, listOf(block), Tolerance.DEFAULT))
    }

    @Test
    fun aTopPushedInBetweenLeaningWallsFollowsThem() {
        // A trapezoid 10 wide at the bottom and 8 at 4 high, laid 6 deep: two walls lean in by one in four.
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(9.0, 4.0), Vec2(1.0, 4.0)))
        val prism = Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 6.0, "block").orThrow()
        val face = FaceName("block.side2")
        val before = checkedProperties(prism).volume
        val moved = assertNotNull(Arranged.movedOrNull(prism, face, -0.5, Tolerance.DEFAULT))
        // From 3.5 high to 4 the width goes from 8.25 to 8.
        assertNear(before - 0.5 * (8.25 + 8.0) / 2.0 * 6.0, checkedProperties(moved).volume, 1e-6, "volume")
        assertEquals(prism.faces.size, moved.faces.size)
        assertTrue(BodyCheck.soundSince(moved, listOf(prism), Tolerance.DEFAULT))
    }

    @Test
    fun aRoundSidePushedInNarrowsTheCylinder() {
        val boss = Solids.cylinder(3.0, 4.0, "block").orThrow()
        val side = boss.faces.first { it.surface is dittocad.kernel.geometry.Cylinder }
        val moved = assertNotNull(Arranged.movedOrNull(boss, side.name, -0.5, Tolerance.DEFAULT))
        assertNear(kotlin.math.PI * 2.5 * 2.5 * 4.0, checkedProperties(moved).volume, 1e-6, "volume")
        assertTrue(BodyCheck.soundSince(moved, listOf(boss), Tolerance.DEFAULT))
    }
}
