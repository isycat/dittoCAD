package dittocad.kernel

import dittocad.kernel.check.Rings
import dittocad.kernel.check.RingsWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.BoxTreeWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Counted scale tests for [Rings]:
 * - Full-body checks build one BoxTree of turned faces (not two).
 * - Non-coaxial overlapping turned faces are rejected by `coaxial` before checking shared-edge adjacency, staying
 *   constant across 10 vs 1,000 unrelated cylinders.
 */
class RingsScaleWorkTest {
    private val tolerance = Tolerance.DEFAULT

    private fun perforatedPlate(holes: Int): Body {
        val length = holes * 3.0 + 8.0
        val loops = List(holes) { i -> ProfileLoop.Round(Vec2(4.0 + i * 3.0, 5.0), 1.0) }
        return Solids.extrude(Profile(Profile.rectangle(length, 10.0).outer, loops), Frame.WORLD, 4.0, "plate").orThrow()
    }

    @Test
    fun fullBodyRingsBuildsOneBoxTreePerTurnedFace() {
        val plate = perforatedPlate(50)
        val boxes0 = BoxTreeWork.boxes
        assertNull(Rings(tolerance).of(plate))
        val built = BoxTreeWork.boxes - boxes0
        assertEquals(plate.faces.size.toLong(), built, "Rings must build one BoxTree (not two) over turned faces")
    }

    @Test
    fun nonCoaxialOverlappingCylindersPerformZeroEdgeAdjacencyChecksAcrossTenAndThousandFaces() {
        fun measure(unrelated: Int): Long {
            val plate = perforatedPlate(unrelated)
            // Skewed cylinder whose box overlaps the first hole's cylinder but whose axis is not coaxial with any face.
            val skew = cylinder(1.5, 6.0, Frame.fromZ(Vec3(4.0, 5.0, 2.0), Vec3(1.0, 1.0, 1.0).normalized()), "skew")
            val combined = Body(plate.faces + skew.faces)
            val fresh = skew.faces.filter { it.surface is Cylinder }
            val adj0 = RingsWork.adjacencyChecks
            assertNull(Rings(tolerance).of(combined, fresh = fresh))
            return RingsWork.adjacencyChecks - adj0
        }

        val small = measure(10)
        val large = measure(1_000)
        assertEquals(2L, small, "skew cylinder checks only its own 2 coaxial caps, 0 unrelated holes (10 holes)")
        assertEquals(small, large, "edge-adjacency checks must stay identical across 10 vs 1,000 unrelated holes")
    }
}
