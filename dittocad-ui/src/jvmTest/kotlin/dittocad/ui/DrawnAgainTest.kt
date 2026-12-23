package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Ray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The other parts drawn again at a drag's step only where they were made anew or placed elsewhere (PERF-60) are drawn
 * as a drawing of every part, made afresh for the document as it then is, draws them: the same bodies, each where it
 * stands, of the same part.
 */
class DrawnAgainTest {
    /** Each body drawn by [session]'s view, by its id: its part, its faces' count and its mesh's box. */
    private fun drawn(session: Session): Map<String, Triple<PartId, Int, List<Double>>> = session.view.drawing.let { drawing ->
        drawing.scene.bodies.associate { body ->
            val box = assertNotNull(body.mesh.box)
            body.id to Triple(drawing.partOf(body.id), body.mesh.faces.size, listOf(box.min, box.max).flatMap { listOf(it.x, it.y, it.z) })
        }
    }

    private fun assertDrawnAlike(
        expected: Map<String, Triple<PartId, Int, List<Double>>>,
        actual: Map<String, Triple<PartId, Int, List<Double>>>,
    ) {
        assertEquals(expected.keys, actual.keys, "the same bodies")
        for ((id, want) in expected) {
            val got = actual.getValue(id)
            assertEquals(want.first, got.first, "$id of its part")
            assertEquals(want.second, got.second, "$id with its faces")
            assertTrue(want.third.zip(got.third).all { (a, b) -> kotlin.math.abs(a - b) <= SAME }, "$id where it stands: $want, $got")
        }
    }

    @Test
    fun theOtherPartsDrawnAtEachStepOfADragAreAsAFreshDrawingDrawsThem() {
        val parts = (1..COUNT).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = parts.mapIndexed { i, part -> PartPlace(part.id, listOf(i * APART, 0.0, 0.0)) }
        val session = Session(Document(parts = parts, nextPart = COUNT + 1, places = places), "dragged").also { it.view.enterPart(null) }
        val dragged = PartId("P2")
        val face = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == dragged }
        session.view.select(Selection.Part(dragged))
        val from = faceMiddle(face) + Vec3(0.0, 0.0, ABOVE)
        val drag = assertNotNull(session.partDragAt(Pick.OnFace(face), Ray(from, -Vec3.Z), Vec3.Z))
        val carried = session.view.othersCarried
        repeat(STEPS) { step ->
            session.dragPart(drag, Ray(from + Vec3(0.0, -2.0 * (step + 1), 0.0), -Vec3.Z))
            val fresh = Session(session.document, "fresh").also { it.view.enterPart(null) }
            fresh.view.select(Selection.Part(dragged))
            assertDrawnAlike(drawn(fresh), drawn(session))
        }
        assertTrue(session.view.othersCarried - carried >= STEPS, "each step drew the other parts only where they changed")
        session.endGesture()
        assertTrue(!drag.blocked, "the drag went")
    }

    @Test
    fun anUndoOfSeveralEditsOfOnePartDrawsTheOthersOnlyWhereTheyChanged() {
        val parts = (1..COUNT).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i")
        }
        val places = parts.mapIndexed { i, part -> PartPlace(part.id, listOf(i * APART, 0.0, 0.0)) }
        val session = Session(Document(parts = parts, nextPart = COUNT + 1, places = places), "undone")
        val edited = PartId("P2")
        session.view.enterPart(edited)
        val block = session.part.features.first().id
        session.beginGesture()
        repeat(STEPS) { step ->
            session.update(block) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${12 + step} mm")) }
        }
        session.endGesture()
        session.view.shown
        val carried = session.view.othersCarried
        session.undo()
        assertDrawnAlike(drawn(Session(session.document, "fresh").also { it.view.enterPart(edited) }), drawn(session))
        session.redo()
        assertDrawnAlike(drawn(Session(session.document, "fresh").also { it.view.enterPart(edited) }), drawn(session))
        assertEquals(2, session.view.othersCarried - carried, "the undo and the redo drew the other parts only where they changed")
    }

    private companion object {
        const val COUNT = 6
        const val APART = 40.0
        const val ABOVE = 100.0
        const val STEPS = 4
        const val SAME = 1e-9
    }
}
