package dittocad.kernel.math

import dittocad.kernel.geometry.retainedBytes
import dittocad.kernel.geometry.retainedOf
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The kernel's box tree keeps its nodes and item boxes in flat arrays of numbers rather than per-node objects, and
 * [floatBoxTree] packs them in outward-rounded single precision at half the room for callers that test exact geometry
 * on each hit (the RC buggy's triangle trees during a collision search held ~90 MB of objects and double corners).
 */
class BoxTreeHeldJvmTest {
    private val random = Random(42)

    private fun sampleBoxes(count: Int): List<Aabb> = List(count) {
        val x = random.nextDouble(-100.0, 100.0)
        val y = random.nextDouble(-100.0, 100.0)
        val z = random.nextDouble(-100.0, 100.0)
        Aabb(x, y, z, x + random.nextDouble(0.1, 5.0), y + random.nextDouble(0.1, 5.0), z + random.nextDouble(0.1, 5.0))
    }

    @Test
    fun aDoubleBoxTreeHoldsNoNodeOrAabbObjectsAndStaysPacked() {
        val boxes = sampleBoxes(ITEMS)
        val tree = BoxTree(boxes)
        assertEquals(0, retainedOf(tree, "Aabb"), "no Aabb objects held in tree")
        assertEquals(0, retainedOf(tree, "Vec3"), "no Vec3 objects held in tree")
        val bytes = retainedBytes(tree)
        assertTrue(bytes < DOUBLE_BYTES_PER_ITEM * ITEMS, "$bytes bytes held for $ITEMS boxes")
    }

    @Test
    fun aFloatBoxTreeHoldsUnderFortyBytesPerItemAndNoDoubleArrays() {
        val boxes = sampleBoxes(ITEMS)
        val lows = DoubleArray(ITEMS * AXES)
        val highs = DoubleArray(ITEMS * AXES)
        boxes.forEachIndexed { i, box ->
            lows[i * AXES] = box.minX
            lows[i * AXES + 1] = box.minY
            lows[i * AXES + 2] = box.minZ
            highs[i * AXES] = box.maxX
            highs[i * AXES + 1] = box.maxY
            highs[i * AXES + 2] = box.maxZ
        }
        val tree = floatBoxTree(lows, highs)
        assertEquals(0, retainedOf(tree, "Aabb"), "no Aabb objects held in float tree")
        assertEquals(0, retainedOf(tree, "double[]"), "no DoubleArray held in float tree")
        val bytes = retainedBytes(tree)
        assertTrue(bytes < FLOAT_BYTES_PER_ITEM * ITEMS, "$bytes bytes held for $ITEMS boxes in float tree")
    }

    @Test
    fun aFloatBoxTreeFindsEveryHitAnExactDoubleTreeFinds() {
        val boxes = sampleBoxes(SMALL) + listOf(Aabb(0.1, 0.1, 0.1, 1.1, 1.1, 1.1))
        val lows = DoubleArray(boxes.size * AXES)
        val highs = DoubleArray(boxes.size * AXES)
        boxes.forEachIndexed { i, box ->
            lows[i * AXES] = box.minX
            lows[i * AXES + 1] = box.minY
            lows[i * AXES + 2] = box.minZ
            highs[i * AXES] = box.maxX
            highs[i * AXES + 1] = box.maxY
            highs[i * AXES + 2] = box.maxZ
        }
        val exact = BoxTree(boxes)
        val floats = floatBoxTree(lows, highs)
        repeat(QUERIES) {
            val probe = sampleBoxes(1).single()
            val margin = random.nextDouble(0.0, 1.0)
            assertTrue(floats.overlapping(probe, margin).containsAll(exact.overlapping(probe, margin)))
            assertEquals(exact.hasOverlapping(probe, margin) || floats.hasOverlapping(probe, margin), floats.hasOverlapping(probe, margin))
            val point = Vec3(probe.minX, probe.minY, probe.minZ)
            assertTrue(floats.holding(point, margin).containsAll(exact.holding(point, margin)))
        }
        // Boundary value 0.1 lies between two floats; outward rounding still holds exact hits on both corners.
        assertTrue(boxes.lastIndex in floats.holding(Vec3(0.1, 0.1, 0.1), 0.0))
        assertTrue(boxes.lastIndex in floats.holding(Vec3(1.1, 1.1, 1.1), 0.0))
        val exactPairs = LinkedHashSet<Long>()
        val floatPairs = LinkedHashSet<Long>()
        val shift = Transform.translation(Vec3(1.5, -0.5, 0.25))
        exact.overlapping(exact, 0.5, shift) { a, b ->
            exactPairs += (a.toLong() shl Int.SIZE_BITS) or b.toLong()
            false
        }
        floats.overlapping(floats, 0.5, shift) { a, b ->
            floatPairs += (a.toLong() shl Int.SIZE_BITS) or b.toLong()
            false
        }
        assertTrue(floatPairs.containsAll(exactPairs), "float pair walk finds every exact pair")
    }

    @Test
    fun aTreeBeyondTwoByteIndicesFindsItemsAtBothEnds() {
        val many = Char.MAX_VALUE.code + 2
        val lows = DoubleArray(many * AXES) { (it / AXES).toDouble() }
        val highs = DoubleArray(many * AXES) { (it / AXES) + 0.5 }
        val tree = floatBoxTree(lows, highs)
        for (item in listOf(0, many - 2, many - 1)) {
            val at = item + 0.25
            assertTrue(item in tree.holding(Vec3(at, at, at), 0.0), "item $item found")
        }
    }

    private companion object {
        const val AXES = 3
        const val ITEMS = 1000
        const val SMALL = 200
        const val QUERIES = 100
        const val DOUBLE_BYTES_PER_ITEM = 68L
        const val FLOAT_BYTES_PER_ITEM = 38L
    }
}
