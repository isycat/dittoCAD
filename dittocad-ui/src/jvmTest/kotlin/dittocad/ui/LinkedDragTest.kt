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

/**
 * What a link made by snapping holds moves in the same shown result as what it is linked to (owner, 2026-11-18): with
 * the engine's results coming one at a time, as they do on the engine's thread, no result shown has the linked top
 * anywhere but on the plate's. Each step of the drag costs the engine runs counted here.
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

    private fun topOf(id: FeatureId): Double = session.evaluation.bodies.getValue(BodyId(id.value)).vertices.maxOf { it.position.z }

    /** A 10 mm square post 10 mm tall standing at [x], its top snapped and linked to the face at [onTop]. */
    private fun postLinkedTo(x: Int, onTop: Vec3): FeatureId {
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("$x mm", "0 mm", "0 mm")))
        settle()
        val post = session.part.features.last().id
        session.view.select(Selection.Feature(post))
        val (feature, handles) = assertNotNull(handlesShown(session), "the post has handles")
        val handle = handles.first { it.name == HandleName.DISTANCE }
        session.bringTo(Reaching(feature, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(onTop.z, topOf(post), 1e-9, "snapped onto the face")
        return post
    }

    /**
     * Drags the plate's thickness from 21 to 26 mm, one step at a time, each step's runs let through one by one: none
     * shows a top of [posts] off the plate's. The engine runs each step took.
     */
    private fun dragged(posts: List<FeatureId>): List<Int> {
        session.beginGesture()
        val runs = (21..26).map { thickness ->
            session.change(session.part.withParameter("thickness", "$thickness mm"))
            var ran = 0
            while (waiting.isNotEmpty()) {
                next()
                ran++
                posts.forEach { assertEquals(topOf(plate), topOf(it), 1e-9, "a result shown with the plate's top at ${topOf(plate)}") }
            }
            ran
        }
        session.endGesture()
        settle()
        assertEquals(26.0, topOf(plate), 1e-9)
        posts.forEach { assertEquals(topOf(plate), topOf(it), 1e-9, "where the drag ended") }
        return runs
    }

    @Test
    fun aPostLinkedToThePlatesTopIsNeverShownApartFromItAsTheTopIsDragged() {
        settle()
        val post = postLinkedTo(-30, Vec3(30.0, 20.0, 20.0))
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun aChainOfTwoLinksFollowsTheTopAtEachStep() {
        settle()
        val first = postLinkedTo(-30, Vec3(30.0, 20.0, 20.0))
        val second = postLinkedTo(-50, Vec3(-25.0, 5.0, 20.0))
        assertEquals(List(6) { RUNS_TWO_LINKS }, dragged(listOf(first, second)), "engine runs at each step")
    }

    private companion object {
        // The step itself, which solves both links of a chain, then one run as the window follows them after it.
        const val RUNS_ONE_LINK = 2
        const val RUNS_TWO_LINKS = 2
    }
}
