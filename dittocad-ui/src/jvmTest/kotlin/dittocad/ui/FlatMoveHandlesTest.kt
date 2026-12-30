package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The move tool's handles threw "a zero vector has no direction" and the window went down.
 * A volume squashed flat by its scale still gets its move handle, each arrow along its own axis.
 */
class FlatMoveHandlesTest {
    @Test
    fun aVolumeScaledToNothingStillHasItsMoveHandle() {
        val (made, box) = Part().adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"))
        val session = Session(made.updating(box) { it.copy(scale = "0") }, "flat")
        val handles = session.locationHandlesOf(listOf(Mover.Volume(box)))
        assertEquals(3, handles.size, "an arrow along each axis")
        assertTrue(handles.all { abs(it.direction.length - 1.0) < 1e-9 }, "each a direction: ${handles.map { it.direction }}")
    }

    @Test
    fun aPartPlacedWithNoAxesStillHasItsMoveHandle() {
        val document = Document().updatingPart(PartId("P1")) { part ->
            part.adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
        }
        val flat = document.copy(
            places = listOf(PartPlace(PartId("P1"), listOf(0.0, 0.0, 0.0), listOf(0.0, 0.0, 0.0), listOf(0.0, 1.0, 0.0))),
        )
        val session = Session(flat, "flat").also { it.view.enterPart(null) }
        val handles = session.locationHandlesOf(listOf(Mover.Part(PartId("P1"))))
        assertEquals(3, handles.size, "an arrow along each axis")
        assertTrue(handles.all { abs(it.direction.length - 1.0) < 1e-9 }, "each a direction: ${handles.map { it.direction }}")
        session.view.select(Selection.Part(PartId("P1")))
        session.openMove(ToolHandle.MOVE)
        assertTrue(session.toolHandles()?.second.orEmpty().isNotEmpty(), "and the move tool's arrows and rings show")
    }
}
