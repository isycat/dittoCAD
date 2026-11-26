package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A search for clashes begun again, as an edit or a part's fillets found as the file opens begins it, asks only what
 * changed: the pairs it was asking of parts unchanged go on to their answers, which the next search takes, and a pair
 * its budget did not suffice for is never given it again. On the RC buggy the search began again 95 times as its parts'
 * fillets were found, and the last one asked nearly every pair anew.
 */
class ClashRestartTest {
    private fun cube(document: Document, name: String, at: Vec3): Document = document.addingPart(name).let { (more, part) ->
        more.updatingPart(part) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
            .let { Joining.placing(it, mapOf(part to Transform.translation(at))) }
    }

    // Three 10 mm cubes, each half into the others: three pairs, each a clash.
    private val three = Document().updatingPart(PartId("P1")) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.let { cube(it, "Other", Vec3(5.0, 0.0, 0.0)) }.let { cube(it, "Third", Vec3(0.0, 5.0, 0.0)) }

    /** Work behind the engine, kept to be run a step at a time as the window would between frames, [behindWidth] pairs at once. */
    private class Behind(override val behindWidth: Int) : Evaluations {
        val waiting = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(Result.success(work()))

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            waiting.addLast { done(work()) }
        }

        override val hasBesides: Boolean get() = true
    }

    /**
     * An edit that leaves the parts being asked about as they were lets their pairs end: the next search takes their
     * answers and asks only the pair never asked. Before, each was dropped and asked again from the start.
     */
    @Test
    fun aPairBeingAskedOfPartsAnEditLeavesBeIsNotAskedAgain() {
        val behind = Behind(behindWidth = 2)
        val crowded = Session(three, "asked midway", evaluations = behind).also { it.view.enterPart(null) }
        // Counted where the pairs are given out, on this thread: the two asked side by side each run on a thread of
        // their own, and the second may still be running as the first answer is taken.
        behind.waiting.removeFirst()()
        assertEquals(2, crowded.clashSearch?.asked, "two pairs asked side by side, one answer taken")
        // A fourth cube far from the three: what they are and where they stand is as it was.
        crowded.changeDocument(cube(crowded.document, "Far", Vec3(100.0, 0.0, 0.0)))
        while (behind.waiting.isNotEmpty()) behind.waiting.removeFirst()()
        // Each pair asked twice: told to clash from its meshes, then measured.
        assertEquals(3 * 2, crowded.clashPairsAsked, "the one being asked as the edit came is not asked again")
        assertEquals(3, crowded.clashes().size)
    }

    /**
     * A pair whose first budget did not suffice is asked to its end by the next search, after the others, and never
     * given the budget again: on the RC buggy each search begun again spent it anew on every such pair.
     */
    @Test
    fun aPairOverItsBudgetIsNotGivenItAgainByTheNextSearch() {
        val opened = Session(three, "over again")
        val placing = assertNotNull(opened.placing)
        val evaluationOf = { id: PartId -> opened.resultOf(id).evaluation }
        val first = Clashing.Search(opened.document, evaluationOf, placing, before = null, budget = 0)
        repeat(3) { first.step() }
        assertTrue(first.settling && !first.done, "every pair over its budget, none asked to its end")
        first.drop()
        val next = Clashing.Search(opened.document, evaluationOf, placing, before = first.soFar(), budget = 0)
        while (!next.done) next.step()
        assertEquals(3, next.asked, "each pair asked once, to its end")
        assertEquals(3, next.found().clashes.size)
        assertEquals(emptyList(), next.found().uncompared)
    }
}
