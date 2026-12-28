package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.unionSeeingAdded
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AddedLumpsTest {
    private val fit = Tolerance.DEFAULT
    private val block = box(2.0, 3.0, 3.0)
    private val bar = box(4.0, 1.0, 1.0, Vec3(-1.0, 1.0, 1.0), "bar")

    @Test
    fun addedLumpsUseOneArrangementIndependentOfOtherSolids() {
        fun pairs(count: Int): Long {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + i * 2.0), "other$i") }
            val stock = Body(block.faces + others.flatMap { it.faces })
            val runs = Booleans.runs
            val before = BooleanWork.pairs
            val (made, lumps) = unionSeeingAdded(stock, bar, fit).orThrow()
            val worked = BooleanWork.pairs - before
            assertEquals(1L, Booleans.runs - runs)
            assertTrue(worked > 0)
            assertEquals(2, lumps.size)
            lumps.forEach { assertNear(1.0, checkedProperties(it).volume) }
            val far = others.last().faces.last()
            assertSame(far, made.faceCalled(far.name))
            return worked
        }
        assertEquals(pairs(10), pairs(1000))
    }

    @Test
    fun addedMaterialMatchesACutInTheOtherDirection() {
        val tools = listOf(
            bar,
            box(2.0, 3.0, 3.0, Vec3.X * 2.0, "flush"),
            box(1.0, 1.0, 1.0, Vec3(0.5, 1.0, 1.0), "buried"),
            box(1.0, 1.0, 1.0, Vec3.X * 4.0, "apart"),
            cylinder(1.0, 4.0),
        )
        for (tool in tools) {
            val (made, lumps) = unionSeeingAdded(block, tool, fit).orThrow()
            val union = Booleans.union(block, tool).orThrow()
            val extra = Booleans.subtract(tool, block).orThrow()
            assertNear(checkedProperties(union).volume, checkedProperties(made).volume)
            assertEquals(extra.shells.size, lumps.size)
            assertNear(checkedProperties(extra).volume, lumps.sumOf { checkedProperties(it).volume })
            assertEquals(extra.faces.map { it.name }.toSet(), lumps.flatMap { it.faces }.map { it.name }.toSet())
        }
    }
}
