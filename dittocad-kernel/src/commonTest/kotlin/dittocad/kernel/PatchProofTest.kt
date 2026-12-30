package dittocad.kernel

import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.boundedArea
import dittocad.kernel.check.preparePatchProof
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PatchProofTest {
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)

    private fun straight(a: Vertex, b: Vertex): Edge {
        val span = b.position - a.position
        return Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b)
    }

    private fun panel(width: Double = 4.0, bottom: Double = 0.0, gap: Double = 0.0, straightTop: Boolean = false): Face {
        val grid = listOf(Vec3.ZERO, Vec3.X * 6.0).map { point ->
            val start = point + Vec3.Y * gap
            listOf(start, start + Vec3.Z * 4.0)
        }
        val sheet = BSplineSurface(1, 1, knots, knots, grid)
        val a = Vertex(Vec3(0.0, 0.0, bottom))
        val b = Vertex(Vec3(width, 0.0, bottom))
        val c = Vertex(Vec3(4.0, 0.0, 4.0))
        val d = Vertex(Vec3.Z * 4.0)
        val top = if (straightTop) straight(c, d) else Edge(BSplineCurve(1, knots, listOf(c.position, d.position)), 0.0, 1.0, c, d)
        val edges = listOf(straight(a, b), straight(b, c), top, straight(d, a))
        return Face(sheet, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("panel"))
    }

    @Test
    fun matchingTrimsKeepAreaAndVolumeEvenAcrossAGap() {
        for (gap in listOf(0.0, Tolerance.DEFAULT.linear)) {
            val full = panel(gap = gap)
            val area = full.boundedArea()
            val measured = full.measure
            val proof = panel(gap = gap)
            val before = MeasureWork.points
            proof.preparePatchProof(full)
            assertEquals(area, proof.boundedArea())
            assertEquals(measured, proof.measure)
            assertEquals(before, MeasureWork.points)
        }
    }

    @Test
    fun aStraightEdgeCannotBorrowAValueFromAnotherBaseOrOrientation() {
        val full = panel(straightTop = true)
        val trimmed = panel(bottom = 1.0, straightTop = true)
        val copy = panel(straightTop = true)
        val turned = Face(copy.surface, false, copy.loops.map(Loop::reversed), copy.name)
        assertEquals(16.0, full.boundedArea(), Tolerance.DEFAULT.linear)
        val before = MeasureWork.borrowed
        trimmed.preparePatchProof(full)
        turned.preparePatchProof(full)
        assertEquals(before, MeasureWork.borrowed)
        assertEquals(12.0, trimmed.boundedArea(), Tolerance.DEFAULT.linear)
        assertEquals(16.0, turned.boundedArea(), Tolerance.DEFAULT.linear)
    }

    @Test
    fun aChangedBaseOrAdaptiveBoundsRequiresNewIntegration() {
        val full = panel()
        full.boundedArea()
        assertTrue(full.measure.area < 0.0)
        fun check(width: Double, bottom: Double) {
            val fresh = panel(width, bottom)
            val proof = panel(width, bottom)
            val before = MeasureWork.pieces
            proof.preparePatchProof(full)
            val area = proof.boundedArea()
            assertTrue(MeasureWork.pieces > before)
            assertEquals(fresh.boundedArea(), area)
            assertEquals(fresh.measure, proof.measure)
        }
        check(6.0, 0.0)
        check(4.0, 1.0)
    }
}
