package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RuledSlab
import dittocad.kernel.construct.RuledSlabWork
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuledSlabTest {
    private val fit = Tolerance.DEFAULT

    private fun slab(): RuledSlab {
        val blank = box(1.0, 1.0, 2.0, Vec3(1.0, 1.0, -0.5), "tool")
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val ends = listOf(1.0, 2.0)
        val back = BSplineSurface(1, 1, knots, knots, ends.map { x -> ends.map { y -> Vec3(x, y, 1.5) } })
        val faces = blank.faces.map {
            if (it.bounds.minZ == 1.5) Face(back, true, it.loops, it.name) else it
        }
        return RuledSlab(Body(faces), back)
    }

    @Test
    fun anExposedBackSurvivesOnlyOnTheKeptSide() {
        val tool = slab()
        assertTrue(BodyCheck.findings(tool.solid).isEmpty())
        for (height in listOf(1.0, 2.0)) {
            val stock = box(3.0, 3.0, height)
            for (out in listOf(false, true)) {
                val cut = if (out) Booleans.union(stock, tool.solid) else Booleans.subtract(stock, tool.solid)
                val exposed = cut.orThrow().faces.any { it.surface == tool.back }
                assertEquals(out == (height < 1.5), exposed)
                assertEquals(exposed, tool.leavesBack(stock, tool.solid, out, fit))
            }
        }
    }

    @Test
    fun aMissingOrTouchingBackNeedsTheCut() {
        val tool = slab()
        val stock = box(3.0, 3.0, 1.5)
        for (out in listOf(false, true)) {
            assertFalse(tool.leavesBack(stock, tool.solid, out, fit))
            assertFalse(tool.leavesBack(stock, box(1.0, 1.0, 1.0), out, fit))
        }
    }

    @Test
    fun distantSolidsAddNoBackChecks() {
        val tool = slab()
        val counts = listOf(10, 1_000).map { n ->
            val far = (1..n).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (4.0 + it * 2.0), "far$it").faces }
            val stock = Body(box(3.0, 3.0, 1.0).faces + far)
            val before = RuledSlabWork.points
            assertTrue(tool.leavesBack(stock, tool.solid, true, fit))
            RuledSlabWork.points - before
        }
        assertEquals(listOf(1L, 1L), counts)
    }
}
