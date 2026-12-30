package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.RegionWork
import dittocad.kernel.construct.Regions
import dittocad.kernel.construct.SplitWork
import dittocad.kernel.construct.TurnedSectionWork
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.construct.cut
import dittocad.kernel.construct.pieces
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Counted scale checks for construct hot paths: cutting and peeling sketch regions, grouping multi-shell bodies into
 * pieces, and matching faces of a turned section.
 */
class ConstructOpsScaleWorkTest {
    @Test
    fun regionsCutCornerChecksScaleLinearlyAcrossSmallAndLargeGrids() {
        val small = measureGridCut(4)
        val large = measureGridCut(32)
        assertEquals(16, small.crossings)
        assertEquals(1_024, large.crossings)
        assertEquals(40, small.pieces)
        assertEquals(2_112, large.pieces)
        assertTrue(
            large.cornerChecks <= 4L * large.crossings,
            "corner checks on 1,024-crossing grid must stay O(M), got ${large.cornerChecks}",
        )
    }

    @Test
    fun regionsPeelFreeEndChainScalesLinearlyFromTenToThousand() {
        val small = measurePeel(10)
        val large = measurePeel(1_000)
        assertEquals(1, small.regions)
        assertEquals(1, large.regions)
        assertEquals(10L, small.peelSteps, "10-segment tail must peel in 10 steps")
        assertEquals(1_000L, large.peelSteps, "1,000-segment tail must peel in 1,000 steps")
    }

    @Test
    fun bodyPiecesLocateChecksStayBoundedAcrossTenAndHundredHollows() {
        val unitHollow = Booleans.subtract(
            box(20.0, 20.0, 20.0),
            box(10.0, 10.0, 10.0, Vec3(5.0, 5.0, 5.0), "void"),
        ).orThrow()
        val small = measurePieces(unitHollow, 10)
        val large = measurePieces(unitHollow, 100)
        assertEquals(10, small.pieces)
        assertEquals(100, large.pieces)
        assertEquals(10L, small.locateChecks, "10 hollows must run 10 locate checks via BoxTree")
        assertEquals(100L, large.locateChecks, "100 hollows must run 100 locate checks via BoxTree, not 10,000")
        assertNear(7_000.0, small.firstVolume, 1e-6, "hollow piece volume (10)")
        assertNear(small.firstVolume, large.firstVolume, 1e-9, "hollow piece volume (100)")
    }

    @Test
    fun turnedSectionsMatchedChecksStayBoundedAcrossTenAndTwoHundredCopies() {
        val shaft = cylinder(5.0, 20.0, Frame.WORLD, "shaft")
        val small = measureTurnedMatch(shaft, 10)
        val large = measureTurnedMatch(shaft, 200)
        assertEquals(shaft.faces.associate { it.name to it.name }, small.matched)
        assertEquals(small.matched, large.matched, "matched faces must be identical across 10 and 200 copies")
        assertEquals(small.matchChecks, large.matchChecks, "TurnedSections.matched checks must not grow with unrelated faces")
    }

    private data class GridStats(val crossings: Int, val pieces: Int, val cornerChecks: Long)

    private fun measureGridCut(side: Int): GridStats {
        val corners = ArrayList<Vec2>(4 * side)
        val curves = ArrayList<Drawn>(2 * side)
        for (i in 1..side) {
            val a = corners.size
            corners += Vec2(i.toDouble(), 0.0)
            corners += Vec2(i.toDouble(), (side + 1).toDouble())
            curves += Drawn.Line(a, a + 1)
        }
        for (j in 1..side) {
            val a = corners.size
            corners += Vec2(0.0, j.toDouble())
            corners += Vec2((side + 1).toDouble(), j.toDouble())
            curves += Drawn.Line(a, a + 1)
        }
        RegionWork.cornerChecks = 0L
        val cut = Regions.cut(corners, curves)
        return GridStats(cut.crossings.size, cut.curves.size, RegionWork.cornerChecks)
    }

    private data class PeelStats(val regions: Int, val peelSteps: Long)

    private fun measurePeel(tailLength: Int): PeelStats {
        val corners = arrayListOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 10.0), Vec2(0.0, 10.0))
        val curves = arrayListOf<Drawn>(Drawn.Line(0, 1), Drawn.Line(1, 2), Drawn.Line(2, 3), Drawn.Line(3, 0))
        var prev = 1
        for (i in 1..tailLength) {
            val next = corners.size
            corners += Vec2(10.0 + i.toDouble(), 0.0)
            curves += Drawn.Line(prev, next)
            prev = next
        }
        RegionWork.peelSteps = 0L
        val found = Regions.of(corners, curves, Frame.WORLD).orThrow()
        return PeelStats(found.size, RegionWork.peelSteps)
    }

    private data class PiecesStats(val pieces: Int, val locateChecks: Long, val firstVolume: Double)

    private fun measurePieces(unitHollow: Body, count: Int): PiecesStats {
        val faces = (0 until count).flatMap { i ->
            unitHollow.transformed(Transform.translation(Vec3(30.0 * i, 0.0, 0.0)))
                .renamed { FaceName("h$i.${it.value}") }
                .faces
        }
        val combined = Body(faces)
        SplitWork.locateChecks = 0L
        val found = combined.pieces(Tolerance.DEFAULT)
        val checks = SplitWork.locateChecks
        return PiecesStats(found.size, checks, found.first().properties.volume)
    }

    private data class TurnedMatchStats(val matched: Map<FaceName, FaceName?>, val matchChecks: Long)

    private fun measureTurnedMatch(shaft: Body, unrelated: Int): TurnedMatchStats {
        val extra = (1..unrelated).flatMap { i ->
            shaft.transformed(Transform.translation(Vec3(30.0 * i, 0.0, 0.0)))
                .renamed { FaceName("copy$i.${it.value}") }
                .faces
        }
        val made = Body(shaft.faces + extra)
        TurnedSectionWork.matchChecks = 0L
        val matched = TurnedSections.matched(shaft, made, Tolerance.DEFAULT.linear)
        return TurnedMatchStats(matched, TurnedSectionWork.matchChecks)
    }
}
