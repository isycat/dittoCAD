package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.viewport.FaceKey
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A volume cut by a picked construction plane or flat face, one side kept (owner report 230). */
@OptIn(ExperimentalTestApi::class)
class PlaneCutCommandTest {
    private fun volume(session: Session, body: String) = MassProperties.of(session.evaluation.bodies.getValue(BodyId(body))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aPickedPlaneCutsAwayWhatLiesInFrontAndTheInspectorKeepsTheOtherSide() = runComposeUiTest {
        val block = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")
        val plane = FeatureDefinition.Construction(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")))
        val session = Session(Part().adding("block", block).first.adding("plane", plane).first, "block")
        val workspace = Workspace(session)
        assertFalse(workspace.available(Commands.CUT_WITH_PLANE), "not without a plane picked")
        session.view.select(Selection.Feature(FeatureId("F2")))
        assertTrue(workspace.runCommand(Commands.CUT_WITH_PLANE))
        val cut = session.part.features.last()
        assertEquals(FeatureDefinition.PlaneCut(PlaneReference.Construction(FeatureId("F2"))), cut.definition)
        assertEquals(Selection.Feature(cut.id), session.view.selection)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(10.0 * 20.0 * 10.0, volume(session, "F1"), "the block behind the plane at x = 10")
        assertEquals("cut", kindOf(cut))

        setContent { App(workspace) }
        onNodeWithText("In front").performClick()
        waitForIdle()
        assertTrue((session.part.features.last().definition as FeatureDefinition.PlaneCut).flipped)
        assertNear(30.0 * 20.0 * 10.0, volume(session, "F1"), "the block in front of it kept")
    }

    @Test
    fun aPickedFaceCutsAwayWhatStandsBeyondItAndTheCutFollowsTheFace() {
        val plate = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "thickness")
        val post = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("10 mm", "10 mm"), "30 mm")
        val session = Session(Part().withParameter("thickness", "10 mm").adding("plate", plate).first.adding("post", post).first, "plate")
        val top = session.evaluation.bodies.getValue(BodyId("F1")).faces.single { it.name.value == "F1.top" }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        assertTrue(Workspace(session).runCommand(Commands.CUT_WITH_FACE))
        val cut = session.part.features.last()
        assertEquals(PlaneReference.Face(FaceLink(BodyId("F1"), "F1.top")), (cut.definition as FeatureDefinition.PlaneCut).plane)
        assertEquals(emptyList(), session.evaluation.problems)
        assertNear(10.0 * 10.0 * 10.0, volume(session, "F2"), "the post cut level with the plate's top")
        assertNear(40.0 * 40.0 * 10.0, volume(session, "F1"), "the plate below it untouched")
        session.change(session.part.withParameter("thickness", "12 mm"))
        assertNear(10.0 * 10.0 * 12.0, volume(session, "F2"), "the cut follows the face")
    }
}
