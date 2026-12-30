package dittocad.kernel

import dittocad.kernel.construct.Arc
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.RoundOrder
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [RoundOrder] indexes direct round-overlay dependencies once in O(|all|) so [RoundOrder.laidOver] and
 * [RoundOrder.grownUnder] traverse only reachable edges rather than re-scanning all rounds in O(R^3).
 */
class RoundOrderWorkTest {
    private fun round(name: String, first: Set<FaceName>, second: Set<FaceName>, radius: Double = 1.0): Round = Round(
        face = FaceName(name),
        sides = first to second,
        arc = Arc(radius, PI / 2.0, convex = true),
        rails = emptySet(),
        chain = emptySet(),
    )

    private fun buildRounds(unrelated: Int): Pair<List<Round>, List<Round>> {
        // Connected cluster: baseA and baseB both underlie mid; mid underlies top; baseC shares top with mid.
        val baseA = round("baseA", setOf(FaceName("wall1")), setOf(FaceName("wall2")), 1.0)
        val baseB = round("baseB", setOf(FaceName("wall2")), setOf(FaceName("wall3")), 1.0)
        val mid = round("mid", setOf(FaceName("baseA")), setOf(FaceName("baseB")), 0.5)
        val baseC = round("baseC", setOf(FaceName("wall3")), setOf(FaceName("wall4")), 1.0)
        val top = round("top", setOf(FaceName("mid")), setOf(FaceName("baseC")), 0.25)
        val extras = (0 until unrelated).map { i ->
            round("extra$i", setOf(FaceName("wA$i")), setOf(FaceName("wB$i")), 1.0)
        }
        return (listOf(baseA, baseB, mid, baseC, top) + extras) to listOf(baseA, baseB, mid, baseC, top)
    }

    @Test
    fun roundOrderMatchesTransitiveOverlaysAndMitreExpansion() {
        val (all, core) = buildRounds(SMALL_UNRELATED)
        val baseA = core[0]
        val baseB = core[1]
        val mid = core[2]
        val baseC = core[3]
        val top = core[4]
        val order = RoundOrder(all)
        assertEquals(listOf(mid, top), order.laidOver(listOf(baseA)))
        assertEquals(listOf(top), order.directOver(listOf(mid)))
        val grown = order.grownUnder(listOf(baseA), setOf(FaceName("top")))
        assertEquals(setOf(baseA, baseB, mid, baseC), grown.toSet())
    }

    @Test
    fun roundOrderTraversalStepsStayConstantFromTenToThousandUnrelatedRounds() {
        fun measured(unrelated: Int): Long {
            val (all, core) = buildRounds(unrelated)
            val baseA = core.first()
            val order = RoundOrder(all)
            val before = RoundWork.orderSteps
            val grown = order.grownUnder(listOf(baseA), setOf(FaceName("top")))
            val laid = order.laidOver(grown)
            assertEquals(setOf(FaceName("mid"), FaceName("top")), laid.map { it.face }.toSet())
            return RoundWork.orderSteps - before
        }
        assertEquals(measured(SMALL_UNRELATED), measured(LARGE_UNRELATED), "traversal steps must not grow with unrelated rounds")
    }

    private companion object {
        const val SMALL_UNRELATED = 10
        const val LARGE_UNRELATED = 1_000
    }
}
