package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a link made by snapping holds moves in the same shown result as what it is linked to (owner, 2026-11-18): with
 * the engine's results coming one at a time, as they do on the engine's thread, no result shown has the linked top
 * anywhere but on the plate's.
 */
class LinkedDragTest {
    /** The engine's runs, waiting until [next] lets the oldest run. */
    private val waiting = ArrayDeque<() -> Unit>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }
    private val session = Session(sampleWithRisingBlock(), SampleModel.TITLE, evaluations = engine)
    private val plate = FeatureId("F1")

    private fun next() = waiting.removeFirst()()

    private fun settle() {
        while (waiting.isNotEmpty()) next()
    }

    private fun topOf(id: String): Double = session.evaluation.bodies.getValue(BodyId(id)).vertices.maxOf { it.position.z }

    @Test
    fun aPostLinkedToThePlatesTopIsNeverShownApartFromItAsTheTopIsDragged() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        val post = session.part.features.last().id
        session.view.select(Selection.Feature(post))
        val (feature, handles) = assertNotNull(handlesShown(session), "the post has handles")
        val handle = handles.first { it.name == HandleName.DISTANCE }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(feature, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(topOf(plate.value), topOf(post.value), 1e-9, "snapped onto the plate's top")
        session.beginGesture()
        var shown = 0
        (21..26).forEach { thickness ->
            session.change(session.part.withParameter("thickness", "$thickness mm"))
            // Each run the engine finishes may be shown: none shows the post's top off the plate's.
            while (waiting.isNotEmpty()) {
                next()
                shown++
                assertEquals(topOf(plate.value), topOf(post.value), 1e-9, "a result shown with the plate's top at ${topOf(plate.value)}")
            }
        }
        session.endGesture()
        settle()
        assertEquals(26.0, topOf(plate.value), 1e-9)
        assertEquals(topOf(plate.value), topOf(post.value), 1e-9, "where the drag ended")
        assertTrue(shown > 0)
    }
}
