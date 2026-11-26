package dittocad.kernel.boolean

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pairs of overlapping boxes are found with work that grows with the boxes and the pairs found, however the boxes lie:
 * boxes stacked along y or z, every one of which spans the same x, cost what boxes laid out along x cost.
 */
class OverlappingWorkTest {
    @Test
    fun boxesStackedAlongAnyAxisArePairedInNLogNWork() {
        Axis.entries.forEach { axis ->
            val first = stack(COUNT, axis, 0.0)
            val second = stack(COUNT, axis, HALF_STEP)
            val work = BoxTests()
            val found = overlapping(first, second, MARGIN, work, { it }, { it })
            assertEquals(everyPair(first, second), found.map { (a, b) -> first.indexOf(a) to second.indexOf(b) }, "$axis: the pairs")
            val bound = BOUND_FACTOR * (2 * COUNT * ln(2.0 * COUNT) + found.size)
            assertTrue(work.count <= bound, "$axis: ${work.count} box tests, over $bound")
        }
    }

    @Test
    fun theSamePairsAsTestingEveryPair() {
        val first = scattered(SCATTERED, 1)
        val second = scattered(SCATTERED, 2)
        val found = overlapping(first, second, MARGIN, { it }, { it })
        assertEquals(everyPair(first, second), found.map { (a, b) -> first.indexOf(a) to second.indexOf(b) })
    }

    private enum class Axis { X, Y, Z }

    // Unit boxes one after another along [axis], each overlapping the next of the other stack.
    private fun stack(count: Int, axis: Axis, offset: Double): List<Aabb> = List(count) { i ->
        val at = i * STEP + offset
        val low = when (axis) {
            Axis.X -> Vec3(at, 0.0, 0.0)
            Axis.Y -> Vec3(0.0, at, 0.0)
            Axis.Z -> Vec3(0.0, 0.0, at)
        }
        Aabb(low, low + Vec3(1.0, 1.0, 1.0))
    }

    // Boxes of varied size spread over a cube, from a fixed seed.
    private fun scattered(count: Int, seed: Int): List<Aabb> {
        var state = seed.toLong()
        val next = {
            state = (state * MULTIPLIER + INCREMENT) and MASK
            (state ushr SHIFT).toDouble() / (1L shl BITS)
        }
        return List(count) {
            val low = Vec3(next() * SPREAD, next() * SPREAD, next() * SPREAD)
            Aabb(low, low + Vec3(next() * SIZE, next() * SIZE, next() * SIZE))
        }
    }

    private fun everyPair(first: List<Aabb>, second: List<Aabb>): List<Pair<Int, Int>> =
        first.indices.flatMap { i -> second.indices.filter { j -> first[i].overlaps(second[j], MARGIN) }.map { i to it } }

    private companion object {
        const val COUNT = 4000
        const val SCATTERED = 600
        const val STEP = 2.0
        const val HALF_STEP = 1.0
        const val MARGIN = 1e-6
        const val BOUND_FACTOR = 4.0
        const val SPREAD = 100.0
        const val SIZE = 8.0
        const val MULTIPLIER = 6364136223846793005L
        const val INCREMENT = 1442695040888963407L
        const val MASK = Long.MAX_VALUE
        const val SHIFT = 11
        const val BITS = 52
    }
}
