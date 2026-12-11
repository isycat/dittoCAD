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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A search for collisions begun again, as an edit or a part's fillets found as the file opens begins it, asks only what
 * changed: the pairs it was asking of parts unchanged go on to their answers, which the next search takes. On the RC
 * buggy the search began again 95 times as its parts' fillets were found, and the last one asked nearly every pair anew.
 */
class CollisionRestartTest {
    private fun cube(document: Document, name: String, at: Vec3): Document = document.addingPart(name).let { (more, part) ->
        more.updatingPart(part) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
            .let { Joining.placing(it, mapOf(part to Transform.translation(at))) }
    }

    // Three 10 mm cubes, each half into the others: three pairs, each a collision.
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
        // One pair at a time, on one worker behind everything else (owner, 2026-12-01: the check runs cheaply).
        behind.waiting.removeFirst()()
        assertEquals(1, crowded.collisionSearch?.asked, "one pair asked, its answer taken")
        // A fourth cube far from the three: what they are and where they stand is as it was.
        crowded.changeDocument(cube(crowded.document, "Far", Vec3(100.0, 0.0, 0.0)))
        while (behind.waiting.isNotEmpty()) behind.waiting.removeFirst()()
        // Each pair asked twice: told to collide from its meshes, then measured.
        assertEquals(3 * 2, crowded.collisionPairsAsked, "the one being asked as the edit came is not asked again")
        assertEquals(3, crowded.collisions().size)
    }

    /**
     * A piece of the search that comes back while a drag is under way is not handed on; the drag let go with nothing
     * changed starts no evaluation to search again, and the search goes on from where it stood, its collisions measured,
     * never left standing till the next edit.
     */
    @Test
    fun aDragEndedWithNothingChangedLetsTheSearchGoOn() {
        val behind = Behind(behindWidth = 1)
        val crowded = Session(three, "dragged midway", evaluations = behind).also { it.view.enterPart(null) }
        crowded.beginGesture()
        while (behind.waiting.isNotEmpty()) behind.waiting.removeFirst()()
        assertTrue(crowded.workingBehind(), "the search stands while the drag is under way")
        crowded.endGesture()
        assertTrue(behind.waiting.isNotEmpty(), "let go with nothing changed, the search goes on")
        while (behind.waiting.isNotEmpty()) behind.waiting.removeFirst()()
        assertFalse(crowded.workingBehind(), "the search ended and its collisions measured")
        assertEquals(3, crowded.collisions().size)
    }
}
