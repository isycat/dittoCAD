package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Ray
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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

    private data class Work(val distance: Double, val measured: Int, val bodiesAsked: Long, val overlaps: Int)

    private fun clearance(others: Int): Work {
        val session = session(others)
        val asked = Drawing.bodiesAsked
        val found = assertNotNull(session.partClearance())
        val bodiesAsked = Drawing.bodiesAsked - asked
        val pin = PartId("P2")
        session.view.select(Selection.Part(pin))
        val drag = PartDrag(pin, Vec3(100.0, 50.0, 0.0), Vec3.ZERO, Vec3.Z, 0.0)
        val copies = MovedCopies.bodies
        session.dragPart(drag, Ray(Vec3(30.0, 30.0, 100.0), -Vec3.Z), through = true)
        val note = assertNotNull(session.view.partDragSays).second
        assertTrue(Units.shown.volume(PI * 250.0) in note, note)
        assertEquals(copies, MovedCopies.bodies)
        return Work(found.distance, session.clearance.measured, bodiesAsked, session.dragOverlap.compared)
    }

    @Test
    fun twoPartsClearanceReadsTheirFacesAloneAmongFewPartsAndMany() {
        val few = clearance(10)
        val many = clearance(1_000)
        // The pin's axis at (100, 50), radius 5; the plate's nearest corner at (40, 40).
        assertEquals(hypot(60.0, 10.0) - 5.0, few.distance, 1e-7)
        assertTrue(few.measured > 0)
        assertEquals(1, few.overlaps)
        assertEquals(few, many)
        assertEquals(0L, many.bodiesAsked, "no body of the scene asked whose part it is")
    }

    private companion object {
        const val FAR = 1_000
        const val APART = 30
    }
}
