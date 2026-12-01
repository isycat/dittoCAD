package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * "Make it as large as fits" tries one size after another, each a whole fillet made and checked: it must take few
 * rounds, and make what comes before the fillet once for the whole search, however many evaluators try sizes side by
 * side. Work is counted, not timed.
 */
class SizeSearchWorkTest {
    private val rounded = Part()
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .adding("round", BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))), "300 mm")).first

    private fun searched(width: Int): Pair<SizeSearch, Double> {
        val session = Session(rounded, "block")
        val search = SizeSearch(session.document, session.active, session.part.features.last().id, STEP, width) { blend, size ->
            blend.copy(definition = (blend.definition as BlendFeature).copy(size = startingSize(size)))
        }
        return search to assertNotNull(search.search(null, ASKED), "a smaller fillet holds")
    }

    @Test
    fun sizesTriedSideBySideFindTheSameSizeInFewerRounds() {
        val (alone, one) = searched(1)
        val (together, three) = searched(WIDTH)
        assertEquals(one, three, "the same size found either way")
        assertTrue(
            together.rounds * 3 < alone.rounds * 2,
            "parted four ways a round, not two: ${together.rounds} rounds, alone ${alone.rounds}",
        )
    }

    @Test
    fun whatComesBeforeTheFilletIsMadeOnceForTheWholeSearch() {
        val (search, _) = searched(WIDTH)
        // The block once, by the search's own evaluator, then the fillet once for each size tried: the first alone, then
        // at most [WIDTH] a round, each by an evaluator lent what the first made.
        val most = 1 + 1 + search.rounds * WIDTH
        assertTrue(search.computations <= most, "${search.computations} steps made over ${search.rounds} rounds, at most $most")
    }

    private companion object {
        const val STEP = 0.001
        const val ASKED = 300.0
        const val WIDTH = 3
    }
}
