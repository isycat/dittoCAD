package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.EdgeCrossings
import dittocad.kernel.construct.ShellNames
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ShellNamesTest {
    @Test
    fun shorteningNamesLeavesOnlyNewEdgesToCheck() {
        val small = checked(10)
        assertTrue(small > 0)
        assertEquals(small, checked(1000))
    }

    private fun checked(count: Int): Long {
        val distant = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (4.0 + 2.0 * i), "far$i") }
        val stock = Body(distant.flatMap { it.faces })
        val fit = Tolerance.DEFAULT
        assertNull(EdgeCrossings(fit).of(stock))
        val block = box(2.0, 2.0, 2.0)
        val next = Body(block.faces.map { Face(it.surface, it.forward, it.loops, FaceName("cut~wall~${it.name}")) })
        val before = Body(next.faces + stock.faces)
        val work = CheckWork.edges
        val compact = ShellNames("h").compact(before)
        assertNull(EdgeCrossings(fit).of(compact))
        val held = CheckWork.edges - work
        assertEquals(next.faces.sumOf { it.edges.size }.toLong(), held)
        compact.faces.forEachIndexed { i, face ->
            assertSame(before.faces[i].loops, face.loops)
            assertEquals(FaceName("h$i"), face.name)
            assertEquals(setOf(face.name), face.origins)
        }
        return held
    }

    @Test
    fun changedToleranceRechecksEvenAnUnchangedWall() {
        val stock = box(1.0, 1.0, 1.0, Vec3.ZERO, "cut~wall~rim")
        val fit = Tolerance.DEFAULT
        assertTrue(BodyCheck.findings(stock).isEmpty())
        val compact = ShellNames("h").compact(stock)
        val fresh = Body(stock.faces.mapIndexed { i, face -> Face(face.surface, face.forward, face.loops, FaceName("h$i")) })
        val finer = fit.copy(linear = fit.linear / 2.0)
        val initial = CheckWork.edges
        val findings = BodyCheck.findings(compact, finer)
        val checked = CheckWork.edges - initial
        assertTrue(checked > 0)
        val before = CheckWork.edges
        assertEquals(BodyCheck.findings(fresh, finer), findings)
        assertEquals(checked, CheckWork.edges - before)
        assertEquals(fresh.properties.volume, compact.properties.volume)
    }
}
