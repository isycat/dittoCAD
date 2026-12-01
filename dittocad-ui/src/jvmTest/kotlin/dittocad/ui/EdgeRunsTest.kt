package dittocad.ui

import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pieces of edges a snap looks among are read from the points each edge is drawn through, in order, the same pieces
 * as every edge's points taken two by two, past edges drawn through no point or one: and kept as no pair of points each.
 */
class EdgeRunsTest {
    private fun point(at: Int) = Vec3(at.toDouble(), 0.0, 0.0)

    @Test
    fun thePiecesAreEachRunsPointsTwoByTwoInOrder() {
        val runs = listOf(
            emptyList(),
            List(3) { point(it) },
            listOf(point(10)),
            emptyList(),
            List(2) { point(20 + it) },
            List(4) { point(30 + it) },
            emptyList(),
        )
        val pieces = EdgeRuns(runs)
        val expected = runs.flatMap { it.zipWithNext() }
        assertEquals(expected.size, pieces.size)
        assertEquals(expected, List(pieces.size) { pieces.from(it) to pieces.to(it) })
    }

    @Test
    fun runsWithNoPiecesHaveNone() {
        assertEquals(0, EdgeRuns(listOf(emptyList(), listOf(point(1)))).size)
        assertEquals(0, EdgeRuns(emptyList()).size)
    }
}
