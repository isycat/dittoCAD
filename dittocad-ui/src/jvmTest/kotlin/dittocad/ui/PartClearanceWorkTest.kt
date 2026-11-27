package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Two parts' clearance reads the two parts' faces alone, looked up by their bodies, never every face of the scene: the
 * same two parts among 2 others and among 200 read as many faces, ask no body whose part it is, measure as many pairs and
 * find the same clearance. Counted, never timed.
 */
class PartClearanceWorkTest {
    /** A 40 x 40 x 10 plate, a pin of radius 5 standing apart from it, and [others] blocks far from both. */
    private fun session(others: Int): Session {
        val plate = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
            .copy(id = PartId("P1"), name = "Plate")
        val pin = Part().adding(
            "pin",
            ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "30 mm", origin = listOf("100 mm", "50 mm", "0 mm")),
        ).first.copy(id = PartId("P2"), name = "Pin")
        val blocks = (0 until others).map { i ->
            Part().adding(
                "block",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("10 mm", "10 mm"),
                    "10 mm",
                    origin = listOf("${FAR + i * APART} mm", "0 mm", "0 mm"),
                ),
            ).first.copy(id = PartId("P${i + 3}"), name = "Block $i")
        }
        return Session(Document(parts = listOf(plate, pin) + blocks, nextPart = others + 3), "clearance").also {
            it.view.enterPart(null)
            it.view.select(Selection.Rows(listOf(Selection.Part(PartId("P1")), Selection.Part(PartId("P2")))))
        }
    }

    private data class Work(val distance: Double, val faces: Int, val measured: Int, val bodiesAsked: Long)

    private fun clearance(others: Int): Work {
        val session = session(others)
        val faces = PartClearance.facesRead
        val measured = PartClearance.measured
        val asked = Drawing.bodiesAsked
        val found = assertNotNull(PartClearance.of(session.view.shown, PartId("P1"), PartId("P2"), session.view.drawing::bodiesOf))
        return Work(found.distance, PartClearance.facesRead - faces, PartClearance.measured - measured, Drawing.bodiesAsked - asked)
    }

    @Test
    fun twoPartsClearanceReadsTheirFacesAloneAmongFewPartsAndMany() {
        val few = clearance(2)
        val many = clearance(200)
        // The pin's axis at (100, 50), radius 5; the plate's nearest corner at (40, 40).
        assertEquals(hypot(60.0, 10.0) - 5.0, few.distance, Session.CHORD_TOLERANCE * 2)
        assertEquals(few.distance, many.distance, "the same clearance among 2 other parts and 200")
        assertEquals(few.faces, many.faces, "faces read among 2 other parts and 200")
        assertEquals(few.measured, many.measured, "pairs measured among 2 other parts and 200")
        assertEquals(0L, many.bodiesAsked, "no body of the scene asked whose part it is")
    }

    private companion object {
        const val FAR = 1_000
        const val APART = 30
    }
}
