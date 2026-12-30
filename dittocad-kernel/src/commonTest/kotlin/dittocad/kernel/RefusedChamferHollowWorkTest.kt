package dittocad.kernel

import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.HollowWork
import dittocad.kernel.blend.PassedSides
import dittocad.kernel.blend.PassedSidesWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.hollowAt
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RefusedChamferHollowWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun hollowAtVisitsEachPocketEdgeAtMostOnceAcrossScale() {
        val small = hollowEdgeChecks(10)
        val large = hollowEdgeChecks(1_000)
        assertTrue(small > 0L)
        assertEquals(small, large, "hollowAt must visit only the local concave pocket, independent of unrelated boxes")
    }

    private fun hollowEdgeChecks(unrelatedCount: Int): Long {
        val block = Solids.box(Vec3(12.0, 12.0, 8.0), "block").orThrow()
        val pocket = Solids.box(Vec3(6.0, 6.0, 4.0), "pocket", Frame(Vec3(3.0, 3.0, 4.0), Vec3.X, Vec3.Y)).orThrow()
        val hollowed = Booleans.subtract(block, pocket, fit).orThrow()
        val extras = List(unrelatedCount) { i ->
            Solids.box(Vec3(1.0, 1.0, 1.0), "far$i", Frame(Vec3(25.0 + 2.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val stock = Body(hollowed.faces + extras.flatMap { it.faces })
        val floorEdge = hollowed.edges.first { edge ->
            edge.startVertex.position.z == 4.0 && edge.endVertex.position.z == 4.0 &&
                edge.midpoint.x in 3.0..9.0 && edge.midpoint.y in 3.0..9.0
        }
        val before = HollowWork.edgeChecks
        val hollow = assertNotNull(stock.hollowAt(floorEdge, fit, fit))
        val checks = HollowWork.edgeChecks - before
        assertEquals(6.0 * 6.0 * 4.0, hollow.properties.volume, fit.linear)
        // The 5 pocket faces share 8 inside edges plus 4 rim edges = 12 distinct edges total; BFS must check each edge once.
        assertTrue(checks <= 12L, "expected each pocket edge checked at most once (<= 12), got $checks")
        return checks
    }

    @Test
    fun passedSidesSkipsFootSolvesWhenNoSmoothNeighbourOrNoEndReach() {
        val block = Solids.box(Vec3(10.0, 10.0, 6.0), "block").orThrow()
        val step = Solids.box(Vec3(5.0, 10.0, 4.0), "step", Frame(Vec3(5.0, 0.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val lShape = Booleans.subtract(block, step, fit).orThrow()
        val insideEdge = lShape.edges.single { edge ->
            edge.startVertex.position.x == 5.0 && edge.endVertex.position.x == 5.0 &&
                edge.startVertex.position.z == 2.0 && edge.endVertex.position.z == 2.0
        }
        val ask = ChamferAsk(lShape, listOf(insideEdge), emptySet(), Section.Flat(0.5), "ch", fit)
        val ctx = CarriedChamferContext(ask, insideEdge, lShape.facesOn(insideEdge))
        val before = PassedSidesWork.footChecks
        assertNull(PassedSides(ctx).applyTo(lShape))
        assertEquals(before, PassedSidesWork.footChecks, "PassedSides must do zero setback solves when faces have no smooth neighbours")
    }
}
