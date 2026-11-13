package dittocad.viewport

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Halving puts every box with a middle no further along than the middle place's before it, and the rest after, keeping them all. */
class HalvingTest {
    @Test
    fun theMiddlePlaceParts() {
        val random = Random(4)
        repeat(300) { round ->
            val count = 1 + random.nextInt(200)
            // Many alike, as the corners of a regular grid are.
            val lows = DoubleArray(count * 3) { random.nextInt(if (round % 2 == 0) 5 else 1000).toDouble() }
            val highs = DoubleArray(count * 3) { lows[it] + random.nextInt(3) }
            val order = IntArray(count) { it }
            val (from, until) = random.nextInt(count).let { a -> a to (a + 1 + random.nextInt(count - a)) }
            val axis = random.nextInt(3)
            Halving(lows, highs).halve(order, from, until, axis)
            fun key(item: Int) = lows[item * 3 + axis] + highs[item * 3 + axis]
            val middle = (from + until) / 2
            val (before, after) = (from until middle).map { key(order[it]) } to (middle until until).map { key(order[it]) }
            assertTrue((before.maxOrNull() ?: Double.NEGATIVE_INFINITY) <= (after.minOrNull() ?: Double.POSITIVE_INFINITY), "round $round")
            assertEquals((0 until count).toSet(), order.toSet(), "every box kept")
        }
    }
}
