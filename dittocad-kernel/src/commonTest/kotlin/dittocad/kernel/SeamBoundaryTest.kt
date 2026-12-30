package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.SeamBoundary
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeamBoundaryTest {
    private val fit = Tolerance.DEFAULT
    private val block = box(4.0, 4.0, 2.0, name = "block")
    private val side = block.faces.single { it.bounds.max.z == 0.0 }
    private val tool = box(2.0, 2.0, 2.0, Vec3(1.0, 1.0, -1.0), "tool")

    @Test
    fun aCrossingPredictsTheBoxFaceLeftByTheCut() {
        val sweep = box(4.0, 4.0, 2.0, Vec3(2.0, 0.0, -1.0), "sweep")
        val core = Booleans.subtract(block, sweep).orThrow()
        val cut = Booleans.subtract(tool, core).orThrow()
        assertTrue(cut.faces.any { it.surface == side.surface })
        assertEquals(6.0, checkedProperties(cut).volume, fit.linear)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val limits = SeamBoundary(Body(tool.faces + far), fit)
            assertTrue(limits.remains(side, sweep))
            limits.edgesRead
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aSweepCoveringTheCrossingsLeavesNoWitness() {
        val sweep = box(4.0, 4.0, 2.0, Vec3(0.0, 0.0, -1.0), "sweep")
        val core = Booleans.subtract(block, sweep).orThrow()
        val cut = Booleans.subtract(tool, core).orThrow()
        assertFalse(cut.faces.any { it.surface == side.surface })
        assertFalse(SeamBoundary(tool, fit).remains(side, sweep))
        assertEquals(checkedProperties(tool).volume, checkedProperties(cut).volume, fit.linear)
    }

    @Test
    fun hittingTheBorderOrStoppingOnThePlaneIsInconclusive() {
        val sweep = box(1.0, 1.0, 1.0, Vec3.X * 5.0, "sweep")
        val border = box(4.0, 4.0, 2.0, Vec3.Z * -1.0, "rim")
        val end = box(2.0, 2.0, 1.0, Vec3(1.0, 1.0, -fit.linear), "end")
        assertFalse(SeamBoundary(border, fit).remains(side, sweep))
        assertFalse(SeamBoundary(end, fit).remains(side, sweep))
    }

    @Test
    fun aCircleCrossingTheBoxSideProvesThatPartSurvives() {
        val rim = cylinder(0.5, 2.0, Frame(Vec3(1.0, 2.0, 0.0), Vec3.Y, Vec3.Z), "rim")
        val sweep = box(4.0, 4.0, 2.0, Vec3(2.0, 0.0, -1.0), "sweep")
        val core = Booleans.subtract(block, sweep).orThrow()
        val cut = Booleans.subtract(rim, core).orThrow()
        assertTrue(cut.faces.any { it.surface == side.surface })
        assertEquals(1.5 * PI / 4.0, checkedProperties(cut).volume, fit.linear)
        val counts = listOf(10, 1_000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val limits = SeamBoundary(Body(rim.faces + far), fit)
            val before = Booleans.runs
            assertTrue(limits.remains(side, sweep))
            assertEquals(before, Booleans.runs)
            limits.edgesRead
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aTangentCircleAndACrossingUnderTheSweepProveNothing() {
        val tangent = cylinder(0.5, 2.0, Frame(Vec3(1.0, 2.0, 0.5), Vec3.Y, Vec3.Z), "tangent")
        val low = Vec3(1.0, 2.0, 0.5 - fit.linear / 2.0)
        val grazing = cylinder(0.5, 2.0, Frame(low, Vec3.Y, Vec3.Z), "grazing")
        val crossing = cylinder(0.5, 2.0, Frame(Vec3(1.0, 2.0, 0.0), Vec3.Y, Vec3.Z), "rim")
        val away = box(1.0, 1.0, 1.0, Vec3.X * 5.0, "away")
        val sweep = box(4.0, 4.0, 2.0, -Vec3.Z, "sweep")
        assertFalse(SeamBoundary(tangent, fit).remains(side, away))
        assertFalse(SeamBoundary(grazing, fit).remains(side, away))
        assertFalse(SeamBoundary(crossing, fit).remains(side, sweep))
    }
}
