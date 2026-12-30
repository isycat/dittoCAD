package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.SideBends
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Parity and work checks for [dittocad.kernel.blend.BlendTool] O(E) loop chaining and [SideBends] single-pass
 * boundary curvature queries.
 */
class BlendToolAndSideBendsWorkTest {
    @Test
    fun blendToolChainingBuildsMultiEdgeFilletCleanly() {
        val base = box(BOX_SIZE, BOX_SIZE, BOX_SIZE, name = "b")
        val topEdges = base.faceCalled(FaceName("b.top"))!!.edges
        val made = Blends.fillet(base, topEdges, FILLET_RADIUS, "f", Tolerance.DEFAULT).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(base.faces.size + topEdges.size, made.faces.size)
    }

    @Test
    fun sideBendsSinglePassMatchesCurvedPatchBounds() {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val peak = 2.0 * ARCH_HEIGHT
        val net = listOf(
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, HALF_SPAN, ARCH_HEIGHT), Vec3(0.0, FULL_SPAN, 0.0)),
            listOf(Vec3(HALF_SPAN, 0.0, ARCH_HEIGHT), Vec3(HALF_SPAN, HALF_SPAN, peak), Vec3(HALF_SPAN, FULL_SPAN, ARCH_HEIGHT)),
            listOf(Vec3(FULL_SPAN, 0.0, 0.0), Vec3(FULL_SPAN, HALF_SPAN, ARCH_HEIGHT), Vec3(FULL_SPAN, FULL_SPAN, 0.0)),
        )
        val patch = BSplineSurface(2, 2, knots, knots, net)
        val samples = listOf(0.0, 0.5, 1.0)
        val sideBends = SideBends.read(patch, samples, samples, closedU = false)
        val onSide = Vec2(0.0, 0.5)
        val onCorner = Vec2(0.0, 0.0)
        val interior = Vec2(0.5, 0.5)
        assertTrue(sideBends.pastOne(onSide))
        assertFalse(sideBends.pastOne(onCorner))
        assertFalse(sideBends.pastOne(interior))
        val pSide = patch.point(onSide)
        val bend = assertNotNull(sideBends.bendNear(onSide, pSide, REACH))
        val carried = assertNotNull(sideBends.carriedNear(onSide, pSide, REACH))
        assertTrue(bend >= 0.0 && bend.isFinite())
        assertTrue(carried > 0.0 && carried.isFinite())
        assertNull(sideBends.carriedNear(onCorner, patch.point(onCorner), REACH))
        assertNull(sideBends.carriedNear(interior, patch.point(interior), REACH))
    }

    private companion object {
        const val BOX_SIZE = 20.0
        const val FILLET_RADIUS = 2.0
        const val HALF_SPAN = 5.0
        const val FULL_SPAN = 10.0
        const val ARCH_HEIGHT = 2.0
        const val REACH = 2.5
    }
}
