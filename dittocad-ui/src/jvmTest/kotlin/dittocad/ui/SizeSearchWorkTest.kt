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

    /**
     * Each size tried makes the fillet alone, on what it is made from: nothing made after it is made for a try, however
     * much follows it (the kernel's advice, 2026-12-02).
     */
    @Test
    fun whatComesAfterTheFilletIsNeverMadeForATry() {
        val session = Session(
            rounded.adding("lid", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm")).first,
            "block",
        )
        val round = session.part.features.first { it.name == "round" }
        session.update(round.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "300 mm")) }
        val search = session.blendSearch(session.part.features.first { it.id == round.id })
        assertNotNull(search.search(null, ASKED), "a smaller fillet holds")
        // The block and the lid at most once each, then the fillet alone for each size tried: made for each, the lid
        // would double the count.
        val most = 1 + 1 + 1 + search.rounds * search.width
        assertTrue(search.computations <= most, "${search.computations} steps made over ${search.rounds} rounds, at most $most")
    }

    /**
     * Where the kernel measures how far short of fitting a fillet too large fell, the size that fits is aimed for from
     * it: a post's top rim rounded 1 mm wider than the post is 1 mm short, and the largest round that fits is found in
     * at most two rounds, the size the halving search finds.
     */
    @Test
    fun aFilletThatSaysHowFarShortItFellIsFoundInTwoRounds() {
        val post = Part()
            .adding("post", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm")).first
            .adding("round", BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))), "6 mm")).first
        val session = Session(post, "post")
        val round = session.part.features.first { it.name == "round" }
        val short = assertNotNull(session.blendShort(round), "the round says how far short it fell: ${session.evaluation.problems}")
        val guided = session.blendSearch(round)
        val found = assertNotNull(guided.search(null, POST_ASKED, short), "a smaller round holds")
        assertTrue(guided.rounds <= 2, "found in ${guided.rounds} rounds")
        val halved = session.blendSearch(round)
        assertEquals(halved.search(null, POST_ASKED), found, "the size the halving search finds, in ${halved.rounds} rounds")
    }

    private companion object {
        const val STEP = 0.001
        const val ASKED = 300.0
        const val WIDTH = 3
        const val POST_ASKED = 6.0
    }
}
