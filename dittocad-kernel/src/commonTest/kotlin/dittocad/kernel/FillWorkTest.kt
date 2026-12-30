package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FillWork
import dittocad.kernel.construct.Fills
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

class FillWorkTest {
    private val fit = Tolerance.DEFAULT
    private val block = Solids.box(Vec3(4.0, 4.0, 2.0), "base").orThrow()

    @Test
    fun aMissingPartnerRulesOutAJoinWithoutComparingCurves() {
        val top = block.faces.first()
        fun work(others: Int): List<Long> {
            val boxes = (1..others).flatMap { i ->
                val frame = Frame(Vec3.X * (10.0 * i), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$i", frame).orThrow().faces
            }
            val stock = Body(block.faces + boxes)
            val picked = top.edges.first()
            assertEquals(2, stock.facesOn(picked).size)
            assertTrue(picked in stock.edgesEnding(picked.startVertex))
            val edges = FillWork.candidates
            val pairs = FillWork.comparisons
            val missing = FillWork.unmatched
            assertNull(Fills(stock, setOf(top), fit).result())
            return listOf(FillWork.candidates - edges, FillWork.comparisons - pairs, FillWork.unmatched - missing)
        }
        val expected = listOf(8L, 0L, 1L)
        assertEquals(expected, work(10))
        assertEquals(expected, work(1_000))
    }

    @Test
    fun aNotchLeavesTwoPiecesOfTheSameEdgeToJoin() {
        val frame = Frame(Vec3(1.0, -1.0, 1.0), Vec3.X, Vec3.Y)
        val tool = Solids.box(Vec3(2.0, 2.0, 2.0), "cut", frame).orThrow()
        val stock = Booleans.subtract(block, tool).orThrow()
        val notch = stock.faces.filter { it.name.value.startsWith("cut.") }.toSet()
        assertEquals(4, notch.size)
        val comparisons = FillWork.comparisons
        val made = assertNotNull(Fills(stock, notch, fit).result())
        assertEquals(2L, FillWork.comparisons - comparisons)
        assertEquals(stock.faces.filterNot { it in notch }.map { it.name }, made.faces.map { it.name })
        assertEquals(block.properties.volume, made.properties.volume, fit.linear)
        assertTrue(BodyCheck.findings(made).isEmpty())
    }
}
