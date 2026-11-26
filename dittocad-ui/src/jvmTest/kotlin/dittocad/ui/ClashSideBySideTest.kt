package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A clash search asking several pairs of parts side by side, each on bodies of its own: every answer, and the work
 * counted, as the same search asking one pair at a time finds them.
 */
class ClashSideBySideTest {
    // A row of rods and blocks, each into the next, some turned about the row: ten pairs whose boxes meet, most clashing.
    private val document: Document = (0 until PARTS).fold(Document() to emptyList<PartId>()) { (made, ids), k ->
        val profile = if (k % 2 == 0) ProfileDefinition.Circle("4 mm") else ProfileDefinition.Rectangle("8 mm", "8 mm")
        val (next, id) = if (k == 0) made to PartId("P1") else made.addingPart("Part $k")
        next.updatingPart(id) { it.adding("body", ExtrudeFeature(profile, "12 mm")).first } to ids + id
    }.let { (made, ids) ->
        Joining.placing(
            made,
            ids.withIndex().associate { (k, id) ->
                id to (
                    Transform.translation(Vec3(k * STEP, 0.0, 0.0)) after
                        Transform.rotation(Vec3(1.0, 0.0, 0.0), k * PI / PARTS, Vec3(0.0, 0.0, 6.0))
                    )
            },
        )
    }

    private val opened = Session(document, "side by side")

    private fun search(width: Int, onOwnThreads: Boolean): Clashing.Search = Clashing.Search(
        opened.document,
        { opened.resultOf(it).evaluation },
        assertNotNull(opened.placing),
        before = null,
        // No pair over its budget: one that is asked again to its end, and how much work it takes first depends on what
        // its worker found before, which depends on which worker came free first.
        budget = Long.MAX_VALUE,
        width = width,
        onOwnThreads = onOwnThreads,
    )

    private fun searched(width: Int, onOwnThreads: Boolean): Clashing.Search =
        search(width, onOwnThreads).also { search -> while (!search.done) search.step() }

    /**
     * Asked three at a time on threads of their own, the pairs come to the clashes, the very volumes, and the pairs not
     * compared one at a time finds, having intersected as many pairs of bodies and asked as many pairs.
     */
    @Test
    fun pairsAskedSideBySideAnswerAsPairsAskedOneByOne() {
        val alone = searched(1, onOwnThreads = false)
        val sideBySide = searched(WIDTH, onOwnThreads = true)
        val clashes = { search: Clashing.Search -> search.found().clashes.map { Triple(it.a, it.b, it.volume) } }
        assertTrue(clashes(alone).size >= PARTS - 1, "the rods and blocks clash, each with the next: ${clashes(alone)}")
        assertEquals(clashes(alone), clashes(sideBySide), "the same clashes, of the very same volumes")
        assertEquals(alone.found().uncompared, sideBySide.found().uncompared, "the same pairs not compared")
        assertEquals(alone.exact, sideBySide.exact, "as many pairs of bodies intersected")
        assertEquals(alone.apart, sideBySide.apart, "as many found apart by their meshes")
        assertEquals(alone.asked, sideBySide.asked, "as many pairs asked")
    }

    /**
     * Each step hands back one answer, the next to come, and gives every worker free a pair first: the first asks three
     * at once, and a search of more pairs than that takes a step for each pair it asks.
     */
    @Test
    fun aStepKeepsEveryWorkerAskingAndHandsBackOneAnswer() {
        val search = search(WIDTH, onOwnThreads = true)
        search.step()
        assertTrue(search.pairs > WIDTH, "more pairs than workers: ${search.pairs}")
        assertEquals(WIDTH, search.asked, "the first step sets all $WIDTH workers asking")
        assertEquals(search.pairs - 1, search.found().uncompared.size, "and hands back one answer, the rest still to come")
        var steps = 1
        while (!search.done) {
            search.step()
            steps++
        }
        assertEquals(search.asked, steps, "a step for each pair asked")
    }

    /**
     * Each worker places its own copy of the two parts of the pair it asks, and lets go of every other: it holds two
     * parts' bodies at most, whatever the assembly. Held until no pair left was of them, each worker came to hold a copy
     * of most of the RC buggy's parts. A part is placed again for each pair of it a worker asks, no more work than the
     * pair's own intersection, which reads all of both bodies.
     */
    @Test
    fun eachWorkerHoldsThePairItAsksAlone() {
        listOf(searched(1, onOwnThreads = false), searched(WIDTH, onOwnThreads = true)).forEach { search ->
            assertTrue(search.bodiesHeld <= 2 * WIDTH, "at most two parts' bodies a worker: ${search.bodiesHeld}")
            assertTrue(search.bodiesPlaced <= 2 * search.asked, "placed for the pairs asked: ${search.bodiesPlaced} for ${search.asked}")
        }
    }

    private companion object {
        const val PARTS = 5
        const val WIDTH = 3

        /** How far along the row each part stands from the one before: less than either is long, so each runs into the next. */
        const val STEP = 3.0
    }
}
