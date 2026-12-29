package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.linkingSnap
import dittocad.model.document.locationHolderOf
import dittocad.model.document.withParameterDrivable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a link made by snapping holds moves in the same shown result as what it is linked to (owner, 2026-11-18): with
 * the engine's results coming one at a time, as they do on the engine's thread, no result shown has the linked top
 * anywhere but on the plate's. Each step of the drag costs the engine runs counted here.
 */
class LinkedDragTest {
    /** The engine's runs, waiting until [next] lets the oldest run. */
    private val waiting = ArrayDeque<() -> Boolean>()
    private val previewSteps = mutableListOf<Int>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast {
                val result = ended(work)
                done(result)
                (result.getOrNull() as? Evaluated)?.provisional == true
            }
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

    private fun topOf(id: FeatureId): Double = session.evaluation.solids.getValue(BodyId(id.value)).vertices.maxOf { it.position.z }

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
     * shows a top of [posts] off the plate's, or [above] it. The full runs each step took, with any preview counted in [previewSteps].
     */
    private fun dragged(posts: List<FeatureId>, above: Double = 0.0, heldAt: (FeatureId) -> Double = ::topOf): List<Int> {
        session.beginGesture()
        val runs = (21..26).map { thickness ->
            session.change(session.part.withParameter("thickness", "$thickness mm"))
            var ran = 0
            while (waiting.isNotEmpty()) {
                if (next()) {
                    assertEquals(0, ran, "a preview must precede the full run")
                    assertTrue(previewSteps.lastOrNull() != thickness, "only one preview per step")
                    previewSteps += thickness
                } else {
                    ran++
                }
                posts.forEach {
                    assertEquals(topOf(plate) + above, heldAt(it), 1e-9, "a result shown with the plate's top at ${topOf(plate)}")
                }
            }
            ran
        }
        session.endGesture()
        settle()
        assertEquals(26.0, topOf(plate), 1e-9)
        posts.forEach { assertEquals(topOf(plate) + above, heldAt(it), 1e-9, "where the drag ended") }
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
    fun aPostWhoseHeightIsAParameterFollowsTheTopInTheSameRun() {
        settle()
        session.change(session.part.withParameter("height", "10 mm").withParameterDrivable("height", true))
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post =
            linkedTo(
                session.add("post", ExtrudeFeature(square, "height", origin = listOf("-30 mm", "0 mm", "0 mm"))),
                Vec3(30.0, 20.0, 20.0),
            )
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
        assertEquals("26 mm", session.part.parameters.single { it.name == "height" }.expression, "the parameter set")
        assertEquals("height", (session.part.feature(post).definition as ExtrudeFeature).distance, "still written as the parameter")
    }

    @Test
    fun aFormulaWrittenOverALinkedNumberLetsTheLinkGoSoNoRunFollowsIt() {
        settle()
        val post = postLinkedTo(-30, Vec3(30.0, 20.0, 20.0))
        // No drag sets a formula: writing one sets the number, as typing does, and the link goes.
        session.change(
            session.part.updating(post) {
                it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "thickness - 1 mm"))
            },
        )
        settle()
        assertEquals(emptyList(), session.document.snapLinks, "the formula lets the link go")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(emptyList()), "engine runs at each step")
        assertEquals(25.0, topOf(post), 1e-9, "where the formula puts it")
    }

    /** A 10 mm square post 10 mm tall at x -30 mm, and a boss extruded 5 mm from its top, as [profile] gives the top. */
    private fun bossOnAPost(profile: (FaceLink) -> ProfileDefinition): FeatureId {
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        return session.add("boss", ExtrudeFeature(profile(FaceLink(BodyId(post.value), "${post.value}.top")), "5 mm"))
    }

    @Test
    fun aBossExtrudedFromAFaceFollowsTheTopInTheSameRun() {
        settle()
        val boss = linkedTo(bossOnAPost { ProfileDefinition.Face(it) }, Vec3(30.0, 20.0, 20.0))
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(boss)), "engine runs at each step")
    }

    @Test
    fun aBossExtrudedFromAnOutlineKeptFromAFaceFollowsTheTopInTheSameRun() {
        settle()
        val face = bossOnAPost { ProfileDefinition.Face(it) }
        settle()
        val outline = assertNotNull(session.sweptBy(face), "the outline the face gave")
        session.change(session.part.updating(face) { it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = outline)) })
        val boss = linkedTo(face, Vec3(30.0, 20.0, 20.0))
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(boss)), "engine runs at each step")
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
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "full runs at each step")
        assertEquals((23..26).toList(), previewSteps, "the second full step checks the preview for the next four")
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

    /** A 10 mm square post 10 mm tall, placed at x -30 mm by its location, standing as [standing] leaves it. */
    private fun placedPost(standing: (Feature) -> Feature): FeatureId {
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm"))
        session.change(session.part.updating(post) { standing(it.copy(location = listOf("-30 mm", "0 mm", "0 mm"))) })
        settle()
        return post
    }

    /** [post]'s location handle along Z snapped and linked to the plate's top. */
    private fun locationLinked(post: FeatureId) {
        session.view.select(Selection.Feature(post))
        val handle = handlesOf(session, session.active, HandleOwner.Feature(post)).first { it.name == HandleName.LOCATION[2] }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(post, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
    }

    @Test
    fun aGrownPostMovedByItsLocationFollowsTheTopInTheSameRun() {
        settle()
        val post = placedPost { it.copy(scale = "2") }
        locationLinked(post)
        // Grown twice about its origin, at its foot: its top 20 mm over where its location stands.
        assertEquals(40.0, topOf(post), 1e-9, "its origin snapped onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post), above = 20.0), "engine runs at each step")
    }

    /** A post drawn at (-30, 0, 0), grown twice about the part's zero, never moved nor given an origin of its own. */
    private fun grownAsMade(): FeatureId {
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        session.change(session.part.updating(post) { it.copy(scale = "2") })
        settle()
        return post
    }

    @Test
    fun aGrownPostGivenAPlaceOfItsOwnStaysWhereItStands() {
        settle()
        val post = grownAsMade()
        val before = session.evaluation.bodies.getValue(BodyId(post.value)).bounds
        assertEquals(-60.0, before.minX, 1e-9, "grown about the part's zero")
        session.change(assertNotNull(session.centred(session.document, Mover.Volume(post)).partsById[session.active]))
        settle()
        assertEquals(before, session.evaluation.bodies.getValue(BodyId(post.value)).bounds, "its origin is where it grows about")
    }

    @Test
    fun aGrownPostStandingAsMadeFollowsTheTopInTheSameRun() {
        settle()
        val post = grownAsMade()
        locationLinked(post)
        // Its handle at its origin, the part's zero, where it grows about: its top 20 mm over it.
        assertEquals(40.0, topOf(post), 1e-9, "its origin snapped onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post), above = 20.0), "engine runs at each step")
    }

    @Test
    fun aPostStandingAsMadeWithALinkMadeBeforeItHadAPlaceFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        locationLinked(post)
        // Its place taken back to none of its own, its link kept, as a link made before it had one leaves it.
        val link = session.document.snapLinks.single()
        session.change(session.part.updating(post) { it.copy(location = AT_ORIGIN, origin = AT_ORIGIN) })
        session.changeDocument(session.document.linkingSnap(link))
        settle()
        assertEquals(25.0, topOf(post), 1e-9, "its middle brought onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post), above = 5.0), "engine runs at each step")
    }

    @Test
    fun aReflectedPostMovedByItsLocationFollowsTheTopInTheSameRun() {
        settle()
        // Reflected in the XY plane, it hangs 10 mm under where its location stands.
        val post = placedPost { it.copy(mirroredIn = PlaneReference.Principal(SketchPlane.XY)) }
        locationLinked(post)
        assertEquals(20.0, topOf(post), 1e-9, "its origin snapped onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun aGrownPostsHeightFollowsTheTopInTheSameRun() {
        settle()
        // Grown twice about its foot at (-30, 0, 0): its handle on its top, 20 mm up, each millimetre of it two tall.
        val post = placedPost { it.copy(scale = "2") }
        session.view.select(Selection.Feature(post))
        val handle = handlesOf(session, session.active, HandleOwner.Feature(post)).first { it.name == HandleName.DISTANCE }
        assertEquals(20.0, handle.at.z, 1e-9, "on its top as it stands")
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(post, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(20.0, topOf(post), 1e-9, "snapped onto the face")
        assertEquals("10 mm", (session.part.feature(post).definition as ExtrudeFeature).distance, "its number as it is made")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun aReflectedPostsHeightFollowsTheTopInTheSameRun() {
        settle()
        // Reflected in a plane 16 mm up, it stands from 22 to 32 mm, its end at its foot, its distance running down.
        val post = placedPost { it.copy(mirroredIn = PlaneReference.Principal(SketchPlane.XY, listOf("0 mm", "0 mm", "16 mm"))) }
        session.view.select(Selection.Feature(post))
        val handle = handlesOf(session, session.active, HandleOwner.Feature(post)).first { it.name == HandleName.DISTANCE }
        assertEquals(Vec3(0.0, 0.0, -1.0), handle.direction, "its distance's handle reflected with it")
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(post, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(20.0, footOf(post), 1e-9, "its end snapped onto the face")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post), heldAt = ::footOf), "engine runs at each step")
    }

    private fun footOf(id: FeatureId): Double = session.evaluation.solids.getValue(BodyId(id.value)).vertices.minOf { it.position.z }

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

    @Test
    fun aFaceNothingHeldIsHeldByTheExtensionItsSnapMakesAndFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        val top = FaceReference("${post.value}.top")
        // Moved with another face, the top's place is held neither by the post nor by an extension of it alone.
        session.add("both", FaceMoveFeature(top, "0 mm", others = listOf(FaceReference("${post.value}.bottom"))))
        settle()
        assertEquals(null, session.part.locationHolderOf(top), "nothing holds the top's place yet")
        val handle = handlesOf(session, session.active, HandleOwner.Face(top)).first { it.name == HandleName.LOCATION[2] }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(null, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(20.0, topOf(post), 1e-9, "the post's top carried onto the face")
        assertNotNull(session.part.locationHolderOf(top), "the extension the snap made holds it, so the engine solves it")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    @Test
    fun aFaceCarriedByWhatMadeItFollowsTheTopInTheSameRun() {
        settle()
        val square = ProfileDefinition.Rectangle("10 mm", "10 mm")
        val post = session.add("post", ExtrudeFeature(square, "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        settle()
        val top = FaceReference("${post.value}.top")
        val handle = handlesOf(session, session.active, HandleOwner.Face(top)).first { it.name == HandleName.LOCATION[2] }
        val onTop = Vec3(30.0, 20.0, 20.0)
        session.bringTo(Reaching(null, handle), Reach(onTop, Offset.Zero, handle.lengthReaching(onTop), Snapped.FACE))
        session.answerLink(LinkAnswer.YES)
        settle()
        assertEquals(20.0, topOf(post), 1e-9, "the post's top carried onto the face")
        assertEquals(1, session.part.feature(post).faceLocations.size, "its location held by the post itself")
        assertEquals(List(6) { RUNS_ONE_LINK }, dragged(listOf(post)), "engine runs at each step")
    }

    private companion object {
        // The step itself, which solves the links as it reaches what they hold: no run after it.
        const val RUNS_ONE_LINK = 1
        const val RUNS_TWO_LINKS = 1
    }
}
