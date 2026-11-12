package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.pieceId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Keep pieces together" on a piece of a feature set apart: one volume again, in one change undo takes back. */
class KeepTogetherTest {
    // A 30 x 10 x 10 bar with a slot cut through its middle, set apart: a piece each side.
    private val slot = FeatureId("F2")
    private val session = Session(
        Part().adding("bar", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "10 mm"), "10 mm")).first
            .adding(
                "slot",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("10 mm", "30 mm"),
                    "5 mm",
                    origin = listOf("10 mm", "-10 mm", "-1 mm"),
                    operation = Operation.Cut(),
                    extent = Extent.ThroughAll(Direction.ALONG),
                ),
            ).first.updating(slot) { it.copy(apart = true) },
        "bar",
    )
    private val left = pieceId(slot, BodyId("F1"), null, 1)

    @Test
    fun aPieceOfAFeatureSetApartIsKeptTogetherWithItsOthers() {
        val workspace = Workspace(session)
        assertTrue(left in session.evaluation.bodies, "two pieces at first")
        session.view.select(Selection.Body(left))
        assertTrue(Commands.KEEP_TOGETHER in menuGroups(workspace).flatten().map { it.id }, "in the piece's menu")
        assertTrue(workspace.runCommand(Commands.KEEP_TOGETHER))
        assertFalse(session.part.feature(slot).apart, "the slot no longer sets its pieces apart")
        assertFalse(left in session.evaluation.bodies, "one volume again")
        session.view.select(Selection.Body(BodyId("F1")))
        assertFalse(Commands.KEEP_TOGETHER in menuGroups(workspace).flatten().map { it.id }, "nothing apart, nothing offered")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(true, session.part.feature(slot).apart, "one undo")
    }
}
