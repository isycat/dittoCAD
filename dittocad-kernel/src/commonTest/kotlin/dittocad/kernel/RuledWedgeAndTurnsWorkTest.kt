package dittocad.kernel

import dittocad.kernel.blend.Bend
import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.RuledWedge
import dittocad.kernel.blend.RuledWedgeWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.Turning
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted work and exact-parity checks for [RuledWedge] and [Bend]:
 * - [RuledWedge.foldsOver] caches the last verified non-folding rail triple so calling [RuledWedge.shape]
 *   immediately after [foldsOver] performs zero duplicate fold checks or station evaluations, and scales O(K)
 *   in unique knots without per-station list allocations.
 * - [Bend.carried] and [Bend.turned] match [Transform.rotation] to 1e-12 without allocating rotation matrices.
 */
class RuledWedgeAndTurnsWorkTest {
    private val fit = Tolerance.DEFAULT

    private fun linearRail(spans: Int, offsetY: Double, offsetZ: Double): BSplineCurve {
        val knots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val count = knots.size - 4
        val points = List(count) { i ->
            val t = i.toDouble() / (count - 1)
            Vec3(t * RAIL_LENGTH, offsetY, offsetZ)
        }
        return BSplineCurve(3, knots, points)
    }

    @Test
    fun ruledWedgeCachesNonFoldingRailsAndScalesLinearlyInKnots() {
        val stock = Booleans.union(
            box(BOX_SIZE, BOX_SIZE, STEP_HEIGHT, name = "base"),
            box(STEP_WIDTH, BOX_SIZE, BOX_SIZE, name = "wall"),
            fit,
        ).orThrow()
        val edge = stock.edges.first {
            it.curve is Line &&
                it.midpoint.x in (STEP_WIDTH - 0.1)..(STEP_WIDTH + 0.1) &&
                it.midpoint.z in (STEP_HEIGHT - 0.1)..(STEP_HEIGHT + 0.1)
        }
        val faces = stock.facesOn(edge)
        val ask = ChamferAsk(stock, listOf(edge), emptySet(), Section.Flat(CHAMFER_SIZE), "ch", fit)
        val ctx = CarriedChamferContext(ask, edge, faces)
        assertFalse(ctx.convex, "test edge must be concave so RuledWedge.shape exercises its foldsOver check")
        val ruled = RuledWedge(ctx)

        val smallRails = listOf(linearRail(SMALL_SPANS, 0.0, 0.0), linearRail(SMALL_SPANS, 1.0, 0.0), linearRail(SMALL_SPANS, 0.0, 1.0))
        val checksBefore = RuledWedgeWork.foldChecks
        val stationsBefore = RuledWedgeWork.foldStations
        assertFalse(ruled.foldsOver(smallRails))
        val firstChecks = RuledWedgeWork.foldChecks - checksBefore
        val firstStations = RuledWedgeWork.foldStations - stationsBefore
        assertEquals(1L, firstChecks)
        assertEquals((SMALL_SPANS * 2 + 1).toLong(), firstStations)

        // Immediate repeat (as in WedgeRails.checked followed by RuledWedge.shape) does zero extra fold work.
        val repeatChecksBefore = RuledWedgeWork.foldChecks
        val repeatStationsBefore = RuledWedgeWork.foldStations
        assertFalse(ruled.foldsOver(smallRails))
        assertNotNull(ruled.shape(0.0, 1.0, smallRails))
        assertEquals(0L, RuledWedgeWork.foldChecks - repeatChecksBefore)
        assertEquals(0L, RuledWedgeWork.foldStations - repeatStationsBefore)

        // Station count grows strictly linearly (2*spans + 1) with unique knots.
        val largeRails = listOf(linearRail(LARGE_SPANS, 0.0, 0.0), linearRail(LARGE_SPANS, 1.0, 0.0), linearRail(LARGE_SPANS, 0.0, 1.0))
        val largeStationsBefore = RuledWedgeWork.foldStations
        assertFalse(ruled.foldsOver(largeRails))
        assertEquals((LARGE_SPANS * 2 + 1).toLong(), RuledWedgeWork.foldStations - largeStationsBefore)
    }

    @Test
    fun bendCarriedAndTurnedMatchRotationTransformExactly() {
        val turning = Turning(Vec3(3.0, -2.0, 5.0), Vec3(0.4, 0.9, -0.2).normalized(), Vec3(-0.2, 0.1, 0.05))
        val bend = assertNotNull(Bend.onwards(turning))
        val tightness = turning.curvature.length
        val centre = turning.at + turning.curvature / (tightness * tightness)
        val axis = (turning.along cross turning.curvature).normalized()
        val probe = Vec3(4.5, -1.2, 6.3)

        for (step in listOf(-2.5, -0.3, 0.0, 0.75, 4.2)) {
            val expectedCarried = Transform.rotation(axis, step * tightness, centre).point(probe)
            val actualCarried = bend.carried(probe, step)
            assertTrue(
                expectedCarried.distanceTo(actualCarried) <= 1e-12,
                "carried mismatch at $step: $expectedCarried vs $actualCarried",
            )
            val expectedTurned = Transform.rotation(axis, step * tightness, Vec3.ZERO).point(turning.curvature)
            val actualTurned = bend.turned(step)
            assertTrue(
                expectedTurned.distanceTo(actualTurned) <= 1e-12,
                "turned mismatch at $step: $expectedTurned vs $actualTurned",
            )
        }
    }

    private companion object {
        const val BOX_SIZE = 20.0
        const val STEP_HEIGHT = 8.0
        const val STEP_WIDTH = 8.0
        const val CHAMFER_SIZE = 1.0
        const val RAIL_LENGTH = 10.0
        const val SMALL_SPANS = 10
        const val LARGE_SPANS = 100
    }
}
