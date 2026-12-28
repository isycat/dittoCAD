package dittocad.kernel

import dittocad.kernel.geometry.SpreadStarts
import dittocad.kernel.geometry.Stretches
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpreadStartsTest {
    private data class Start(val i: Int, val j: Int, val least: Double)

    @Test
    fun eachSideOfACreaseIsSearchedEvenAtTheLimitOfReach() {
        for (size in listOf(10, 1000)) {
            val bounds = List(size + 1) { it.toDouble() }
            val spans = Stretches(bounds)
            val reach = 0.125
            for (p in listOf(-1.0, -reach, 0.0, 3.0 - reach, 3.0, 3.0 + reach, 3.5, size + reach, size + 1.0)) {
                val expected = (0 until size).filter { p >= bounds[it] - reach && p <= bounds[it + 1] + reach }
                assertEquals(expected, spans.near(p, reach).toList())
            }
            assertEquals(2, spans.near(3.0, reach).count())
        }
    }

    @Test
    fun aSharedStartKeepsItsFirstBoundAndTiesStayInSearchOrder() {
        val samples = listOf(-0.0, 0.0, 0.0, 1.0, 1.0 + 1.0.ulp, Double.NaN)
        val starts = SpreadStarts(samples, samples)
        val grid = samples.indices.flatMap { i ->
            samples.indices.map { j -> Start(i, j, ((i + j) % 3).toDouble()) }
        }
        for (candidates in listOf(grid, grid.reversed(), grid.take(1), emptyList(), grid.drop(2) + grid)) {
            starts.clear()
            for (candidate in candidates) starts.add(candidate.i, candidate.j, candidate.least)
            starts.order()
            val expected = candidates.distinctBy { samples[it.i].toBits() to samples[it.j].toBits() }.sortedBy { it.least }
            for (candidate in expected) {
                val next = starts.takeBefore(Double.POSITIVE_INFINITY)
                assertTrue(next >= 0)
                assertEquals(candidate, Start(starts.row(next), starts.column(next), starts.least(next)))
            }
            assertEquals(-1, starts.takeBefore(Double.POSITIVE_INFINITY))
        }
    }

    @Test
    fun aTighterGapStopsBeforeEveryRemainingStart() {
        val samples = List(1000) { it.toDouble() }
        val starts = SpreadStarts(samples, samples)
        for (count in listOf(10, 1000, 10)) {
            starts.clear()
            for (i in count - 1 downTo 0) starts.add(i, i, samples[i])
            starts.order()
            assertEquals(0, starts.row(starts.takeBefore(2.0)))
            assertEquals(-1, starts.takeBefore(1.0))
        }
    }
}
