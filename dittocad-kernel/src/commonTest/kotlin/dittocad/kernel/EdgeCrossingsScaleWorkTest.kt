package dittocad.kernel

import dittocad.kernel.check.EdgeCrossings
import dittocad.kernel.check.EdgeCrossingsWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.BoxTreeWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Counted 10 vs 1,000 scale tests for [EdgeCrossings]:
 * - Full-face checks reuse cached `Face.edgeTree` (0 new `BoxTree` boxes built).
 * - Unsettled-edge checks after a local hole move query `Face.edgeTree` in O(log E + k), staying invariant across
 *   10 vs 1,000 unrelated holes on the same face.
 */
class EdgeCrossingsScaleWorkTest {
    private val tolerance = Tolerance.DEFAULT

    private fun perforatedPlate(holes: Int): Body {
        val length = holes * 4.0 + 12.0
        val loops = List(holes) { i -> ProfileLoop.Round(Vec2(6.0 + i * 4.0, 6.0), 1.0) }
        return Solids.extrude(Profile(Profile.rectangle(length, 12.0).outer, loops), Frame.WORLD, 4.0, "plate").orThrow()
    }

    @Test
    fun edgeCrossingsReusesCachedFaceEdgeTreeBuildingZeroNewBoxes() {
        val plate = perforatedPlate(50)
        val top = plate.faceCalled(FaceName("plate.top"))!!
        val unaskedTop = Face(top.surface, top.forward, top.loops, top.name, top.origins)
        val fresh = Body(plate.faces.map { if (it === top) unaskedTop else it })
        // Warm cached Face.edgeTree once.
        unaskedTop.edgeTree
        val boxes0 = BoxTreeWork.boxes
        val check = EdgeCrossings(tolerance)
        assertNull(check.of(fresh, listOf(unaskedTop)))
        assertEquals(0L, BoxTreeWork.boxes - boxes0, "EdgeCrossings must reuse cached Face.edgeTree")
    }

    @Test
    fun unsettledEdgeCheckScalesIndependentlyOfTenAndThousandHoles() {
        fun measure(holes: Int): Pair<Long, Long> {
            val plate = perforatedPlate(holes)
            // Mark start plate checked so only the moved hole's rim is unsettled.
            assertNull(EdgeCrossings(tolerance).of(plate))
            val firstHole = plate.faces.first { it.surface is Cylinder }.name
            val moved = Shells.moveFace(plate, firstHole, -0.2, tolerance).orThrow()
            val movedTop = moved.faceCalled(FaceName("plate.top"))!!
            val unaskedTop = Face(movedTop.surface, movedTop.forward, movedTop.loops, movedTop.name, movedTop.origins)
            val unaskedBody = Body(moved.faces.map { if (it === movedTop) unaskedTop else it })
            unaskedTop.edgeTree
            val boxes0 = BoxTreeWork.boxes
            val checks0 = EdgeCrossingsWork.boxOverlapChecks
            val check = EdgeCrossings(tolerance)
            assertNull(check.of(unaskedBody, listOf(unaskedTop), before = listOf(plate)))
            return (BoxTreeWork.boxes - boxes0) to (EdgeCrossingsWork.boxOverlapChecks - checks0)
        }

        val (smallBoxes, smallChecks) = measure(10)
        val (largeBoxes, largeChecks) = measure(1_000)
        assertEquals(0L, smallBoxes, "cached edgeTree builds 0 boxes (10 holes)")
        assertEquals(0L, largeBoxes, "cached edgeTree builds 0 boxes (1,000 holes)")
        assertEquals(smallChecks, largeChecks, "unsettled-edge overlap checks must stay identical for 10 vs 1,000 holes")
    }
}
