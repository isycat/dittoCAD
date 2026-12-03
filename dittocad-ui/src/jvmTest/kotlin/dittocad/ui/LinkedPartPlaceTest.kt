package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.facePointAt
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A part whose place is linked to a face of another part stands on it in every result shown as the face moves, its place
 * solved where the engine places the parts: each step of the drag costs the engine the one run counted here.
 */
class LinkedPartPlaceTest {
    /** The engine's runs, waiting until [next] lets the oldest run. */
    private val waiting = ArrayDeque<() -> Unit>()
    private val engine = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }
    private val plated = sampleWithRisingBlock()
    private val other = PartId("P9")
    private val session = Session(
        Joining.placing(
            Document.of(plated).let { it.copy(parts = it.parts + plated.copy(id = other, name = "Other")) },
            mapOf(other to Transform.translation(Vec3(200.0, 0.0, 0.0))),
        ),
        SampleModel.TITLE,
        evaluations = engine,
    )
    private val plate = BodyId("F1")

    private fun next() = waiting.removeFirst()()

    private fun settle() {
        while (waiting.isNotEmpty()) next()
    }

    private fun plateTop(): Double = session.resultOf(plated.id).evaluation.solids.getValue(plate).vertices.maxOf { it.position.z }

    /** Where the other part stands as drawn: placed by the links holding its place and then by the joints. */
    private fun otherShown(): Vec3 = session.joined().placements.getValue(other).translation

    /** The other part's place, its height linked to the plate's top at [onTop]. */
    private fun linkHeightTo(onTop: Vec3) {
        settle()
        val bodies = session.resultOf(plated.id).evaluation.solids
        val top = bodies.getValue(plate).faces.single {
            it.surface is Plane && abs(it.surface.signedDistance(onTop)) <= ON && it.normalAt(onTop).z > 0.0
        }
        val anchor = assertNotNull(facePointAt(plated.id, plate, top, onTop, bodies), "the plate's top named")
        val link = SnapLink(SnappedHandle(other, HandleOwner.Part, listOf(HandleNames.LOCATION[2])), anchor)
        session.changeDocument(session.document.linkingSnap(link))
        settle()
    }

    @Test
    fun aPartLinkedToAnotherPartsFaceStandsOnItAtEachStepOfADrag() {
        linkHeightTo(Vec3(30.0, 20.0, 20.0))
        assertEquals(Vec3(200.0, 0.0, 20.0), otherShown(), "its origin brought up to the plate's top, nowhere else")
        assertEquals(20.0, Joining.placementOf(session.document, other).translation.z, 1e-9, "written as its place")
        session.view.enterPart(plated.id)
        session.beginGesture()
        val runs = (21..26).map { thickness ->
            session.change(session.part.withParameter("thickness", "$thickness mm"))
            var ran = 0
            while (waiting.isNotEmpty()) {
                next()
                ran++
                assertEquals(plateTop(), otherShown().z, 1e-9, "a result shown with the plate's top at ${plateTop()}")
            }
            ran
        }
        session.endGesture()
        settle()
        assertEquals(26.0, plateTop(), 1e-9)
        assertEquals(26.0, Joining.placementOf(session.document, other).translation.z, 1e-9, "where the drag ended")
        assertEquals(List(6) { 1 }, runs, "engine runs at each step")
    }

    @Test
    fun aPartPlacedByALinkIsPlacedAgainOnlyWhenWhatItReadsChanges() {
        linkHeightTo(Vec3(30.0, 20.0, 20.0))
        val solves = assertNotNull(session.placing).solves
        val document = session.document
        session.changeDocument(document.copy(parts = document.parts.map { if (it.id == other) it.copy(name = "Renamed") else it }))
        settle()
        assertEquals(solves, assertNotNull(session.placing).solves, "nothing the placing reads changed")
    }

    @Test
    fun aPartsPlaceHeldToAPartWhosePlaceReadsItIsACycle() {
        linkHeightTo(Vec3(30.0, 20.0, 20.0))
        val otherTop = assertNotNull(session.resultOf(other).evaluation.solids[plate]).let { body ->
            val onTop = Vec3(30.0, 20.0, 20.0)
            val top = body.faces.single { it.surface is Plane && abs(it.surface.signedDistance(onTop)) <= ON && it.normalAt(onTop).z > 0.0 }
            assertNotNull(facePointAt(other, plate, top, onTop, session.resultOf(other).evaluation.solids))
        }
        val back = SnapLink(SnappedHandle(plated.id, HandleOwner.Part, listOf(HandleNames.LOCATION[0])), otherTop)
        assertTrue(session.linkCycles(back), "the plate's part waiting for the other, which waits for it")
    }

    private companion object {
        // A point on a face lies on its plane within this.
        const val ON = 1e-9
    }
}
