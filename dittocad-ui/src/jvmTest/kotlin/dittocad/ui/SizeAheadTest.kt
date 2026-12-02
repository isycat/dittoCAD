package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Make it as large as fits" is searched for as a fillet's failure shows, behind everything else, before anyone asks:
 * pressed then, the size found is written at once, with no search begun as it is pressed (owner report, 2026-12-02: it
 * took about a minute on the Wabeco). Pressed while the search is under way, it is written as the search ends. An edit
 * before it is pressed drops the search for the document it no longer stands for.
 */
class SizeAheadTest {
    /** Evaluations at once, with work behind everything else held until the test runs it; nothing is asked aside. */
    private class Held : Evaluations {
        val behind = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))

        override val hasBesides: Boolean get() = true

        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = error("a search begun as the fix is pressed")

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            behind += { done(work()) }
        }

        fun runBehind() {
            while (behind.isNotEmpty()) behind.removeFirst()()
        }
    }

    private val held = Held()
    private val session = Session(
        Part()
            .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("round", BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))), "2 mm")).first,
        "block",
        evaluations = held,
    )
    private val round get() = session.part.features.last()

    private fun sized(size: String) = session.update(round.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = size)) }

    private fun size() = (round.definition as BlendFeature).size

    @Test
    fun theSizeIsFoundAsTheFailureShowsAndWrittenAtOnceWhenPressed() {
        assertNull(session.sizeAhead, "nothing failed, nothing searched")
        sized("300 mm")
        assertEquals(1, held.behind.size, "searched as the failure shows")
        held.runBehind()
        assertNotNull(session.sizeAhead?.found)
        assertNotNull(session.largestBlendFix(round)).apply()
        assertNotEquals("300 mm", size(), "written at once")
        assertNull(session.view.fixWorking)
        assertEquals(SIZE_FOUND, session.view.announced?.name)
    }

    @Test
    fun pressedWhileItSearchesItIsWrittenAsTheSearchEnds() {
        sized("300 mm")
        assertNotNull(session.largestBlendFix(round)).apply()
        assertEquals(round.id, session.view.fixWorking, "the button says it is searching")
        assertEquals("300 mm", size())
        held.runBehind()
        assertNotEquals("300 mm", size())
        assertNull(session.view.fixWorking)
    }

    @Test
    fun anEditBeforeItIsPressedSearchesAgainForTheDocumentAsItStands() {
        sized("300 mm")
        val first = assertNotNull(session.sizeAhead)
        sized("400 mm")
        val second = assertNotNull(session.sizeAhead)
        assertTrue(first !== second && second.document === session.document, "searched again for the document shown")
        held.runBehind()
        assertNotNull(session.largestBlendFix(round)).apply()
        assertNotEquals("400 mm", size())
    }
}
