package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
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

    /** The volume [feature] makes or, for a face move, moves a face of. */
    private fun bodyOf(feature: FeatureId): FeatureId =
        (session.part.feature(feature).definition as? FaceMoveFeature)?.let { FeatureId(it.face.value.substringBefore('.')) } ?: feature

    private fun topOf(id: FeatureId): Double = session.evaluation.bodies.getValue(BodyId(id.value)).vertices.maxOf { it.position.z }

    /** A 10 mm square post 10 mm tall standing at [x], its top snapped and linked to the face at [onTop]. */
    private fun postLinkedTo(x: Int, onTop: Vec3): FeatureId {
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        return linkedTo(session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("$x mm", "0 mm", "0 mm"))), onTop)
    }

    /** A 10 mm square post 10 mm tall sketched at [x], its top snapped and linked to the face at [onTop]. */
    private fun sketchedPostLinkedTo(x: Int, onTop: Vec3): FeatureId {
        val corners = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0)
        val points = corners.mapIndexed { i, (u, v) -> SketchPoint(SketchPointId("P${i + 1}"), u, v) }
        val lines = points.indices.map { i -> SketchCurve.Line(SketchCurveId("C${i + 5}"), points[i].id, points[(i + 1) % 4].id) }
        val square = SketchDefinition(origin = listOf("$x mm", "0 mm", "0 mm"), points = points, curves = lines, nextId = 9)
        val sketch = session.add("post sketch", SketchFeature(square))
        return linkedTo(session.add("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")), onTop)
    }

    /** [post] with its top snapped and linked to the face at [onTop]. */
    private fun linkedTo(post: FeatureId, onTop: Vec3): FeatureId {
        settle()
        session.view.select(Selection.Feature(post))
        val (feature, handles) = assertNotNull(handlesShown(session), "the post has handles")
        val handle = handles.first { it.name == HandleName.DISTANCE }
        session.bringTo(Reaching(feature, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(onTop.z, topOf(bodyOf(post)), 1e-9, "snapped onto the face")
        return post
    }

    /**
     * Drags the plate's thickness from 21 to 26 mm, one step at a time, each step's runs let through one by one: none
     * shows a top of [posts] off the plate's, or [above] it. The engine runs each step took.
     */
    private fun dragged(posts: List<FeatureId>, above: Double = 0.0): List<Int> {
        session.beginGesture()
        val runs = (21..26).map { thickness ->
            session.change(session.part.withParameter("thickness", "$thickness mm"))
            var ran = 0
            while (waiting.isNotEmpty()) {
                next()
                ran++
                posts.forEach {
                    assertEquals(topOf(plate) + above, topOf(it), 1e-9, "a result shown with the plate's top at ${topOf(plate)}")
                }
            }
            ran
        }
        session.endGesture()
        settle()
        assertEquals(26.0, topOf(plate), 1e-9)
        posts.forEach { assertEquals(topOf(plate) + above, topOf(it), 1e-9, "where the drag ended") }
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

    @Test
    fun aSketchedPostFollowsTheTopInTheSameRun() {
        settle()
        val post = sketchedPostLinkedTo(-30, Vec3(30.0, 20.0, 20.0))
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun anExtensionOfAPostsTopFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        val extension = session.add("extension", FaceMoveFeature(FaceReference("${post.value}.top"), "2 mm"))
        linkedTo(extension, Vec3(30.0, 20.0, 20.0))
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun aPostMovedByItsLocationFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        session.view.select(Selection.Feature(post))
        val handle = handlesOf(session, session.active, HandleOwner.Feature(post)).first { it.name == HandleName.LOCATION[2] }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(post, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        // Its handle stands at its middle, half its height under its top.
        assertEquals(25.0, topOf(post), 1e-9, "its middle snapped onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post), above = 5.0), "engine runs at each step")
    }

    @Test
    fun aPostInAnElementMovedByTheElementsLocationFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        session.view.select(Selection.Feature(post))
        session.group()
        settle()
        val element = (session.view.selection as Selection.Element).id
        val handle = handlesOf(session, session.active, HandleOwner.Element(element)).first { it.name == HandleName.LOCATION[2] }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(null, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(25.0, topOf(post), 1e-9, "the element's middle snapped onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post), above = 5.0), "engine runs at each step")
    }

    @Test
    fun aPostWithinAnElementFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        session.view.select(Selection.Feature(post))
        session.group()
        settle()
        linkedTo(post, Vec3(30.0, 20.0, 20.0))
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun aFaceCarriedByItsExtensionsLocationFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        val top = FaceReference("${post.value}.top")
        session.add("extension", FaceMoveFeature(top, "0 mm"))
        settle()
        val handle = handlesOf(session, session.active, HandleOwner.Face(top)).first { it.name == HandleName.LOCATION[2] }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(null, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(20.0, topOf(post), 1e-9, "the post's top carried onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    private companion object {
        // The step itself, which solves the links as it reaches what they hold: no run after it.
        const val RUNS_ONE_LINK = 1
        const val RUNS_TWO_LINKS = 1
    }
}
