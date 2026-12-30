package dittocad.kernel

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Alone
class BoxTreeBuildAllocationJvmTest {
    private fun boxes(count: Int): List<Aabb> = List(count) { i ->
        val x = (i * 17 % 97).toDouble()
        val y = (i * 31 % 89).toDouble()
        val z = (i * 13 % 73).toDouble()
        Aabb(x, y, z, x + 1.0, y + 1.0, z + 1.0)
    }

    @Test
    fun doubleAndFloatTreesMatchQueriesAndStayWithinPackedArrayBudget() {
        val items = boxes(COUNT)
        val ceilings = DoubleArray(COUNT) { it.toDouble() }
        val lows = DoubleArray(COUNT * 3)
        val highs = DoubleArray(COUNT * 3)
        for (i in 0 until COUNT) {
            val b = items[i]
            lows[i * 3] = b.minX
            lows[i * 3 + 1] = b.minY
            lows[i * 3 + 2] = b.minZ
            highs[i * 3] = b.maxX
            highs[i * 3 + 1] = b.maxY
            highs[i * 3 + 2] = b.maxZ
        }

        val probe = Aabb(10.0, 10.0, 10.0, 20.0, 20.0, 20.0)
        val doubleTree = BoxTree(items, ceilings)
        val floatTree = BoxTree(lows, highs)
        val expected = items.indices.filter { items[it].overlaps(probe) }
        assertEquals(expected, doubleTree.overlapping(probe, 0.0))
        assertEquals(expected, floatTree.overlapping(probe, 0.0))

        repeat(WARMUP) {
            BoxTree(items, ceilings)
            BoxTree(lows, highs)
        }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()

        val beforeDouble = bean.getThreadAllocatedBytes(id)
        var doubleHits = 0
        repeat(TRIALS) { doubleHits += BoxTree(items, ceilings).count }
        val bytesPerDoubleItem = (bean.getThreadAllocatedBytes(id) - beforeDouble) / (TRIALS.toLong() * COUNT)

        val beforeFloat = bean.getThreadAllocatedBytes(id)
        var floatHits = 0
        repeat(TRIALS) { floatHits += BoxTree(lows, highs).count }
        val bytesPerFloatItem = (bean.getThreadAllocatedBytes(id) - beforeFloat) / (TRIALS.toLong() * COUNT)

        assertEquals(TRIALS * COUNT, doubleHits)
        assertEquals(TRIALS * COUNT, floatHits)
        assertTrue(bytesPerDoubleItem <= MAX_DOUBLE_BYTES_PER_ITEM, "Expected <= $MAX_DOUBLE_BYTES_PER_ITEM, got $bytesPerDoubleItem")
        assertTrue(bytesPerFloatItem <= MAX_FLOAT_BYTES_PER_ITEM, "Expected <= $MAX_FLOAT_BYTES_PER_ITEM, got $bytesPerFloatItem")
    }

    private companion object {
        const val COUNT = 1_000
        const val WARMUP = 10
        const val TRIALS = 20
        const val MAX_DOUBLE_BYTES_PER_ITEM = 110L
        const val MAX_FLOAT_BYTES_PER_ITEM = 64L
    }
}
