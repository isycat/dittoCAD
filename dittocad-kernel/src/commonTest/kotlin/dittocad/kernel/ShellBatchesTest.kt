package dittocad.kernel

import dittocad.kernel.construct.shellBatches
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.math.Aabb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ShellBatchesTest {
    private fun box(x: Int) = Aabb(x.toDouble(), 0.0, 0.0, x + 1.0, 1.0, 1.0)

    @Test
    fun keepsEachCutInItsFirstDisjointBatch() {
        val boxes = listOf(1, 0, 2, 1, 0, 4, 3, 5, 6, 4, 0, 2).map(::box)
        assertEquals(emptyList(), shellBatches(emptyList()))
        assertEquals(repeatedPacking(boxes) { _, _ -> true }, shellBatches(boxes))
        val meets = { i: Int, j: Int -> i % 2 == j % 2 }
        assertEquals(repeatedPacking(boxes, meets), shellBatches(boxes, meets))
        assertEquals(List(boxes.size) { listOf(it) }, shellBatches(List(boxes.size) { box(0) }))
    }

    private fun repeatedPacking(boxes: List<Aabb>, meets: (Int, Int) -> Boolean): List<List<Int>> {
        val remaining = boxes.indices.toMutableList()
        return buildList {
            while (remaining.isNotEmpty()) {
                val batch = mutableListOf<Int>()
                remaining.removeAll { i ->
                    batch.none { j -> boxes[i].overlaps(boxes[j]) && meets(i, j) }.also { if (it) batch.add(i) }
                }
                add(batch)
            }
        }
    }

    @Test
    fun addingDistantWallsDoesNotAddFaceChecks() {
        for (size in listOf(10, 1000)) {
            val boxes = listOf(box(0), box(1)) + List(size) { box(3 + 2 * it) }
            val asked = mutableListOf<Pair<Int, Int>>()
            val batches = shellBatches(boxes) { i, j -> asked.add(i to j) }
            assertEquals(listOf(1 to 0), asked)
            assertEquals(listOf(boxes.indices.toList() - 1, listOf(1)), batches)
        }
    }

    @Test
    fun stopsBetweenWalls() {
        assertFailsWith<DroppedException> { whileStillWanted({ false }) { shellBatches(listOf(box(0), box(1))) } }
    }
}
