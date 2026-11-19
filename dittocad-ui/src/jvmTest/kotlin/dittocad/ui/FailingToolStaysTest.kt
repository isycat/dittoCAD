package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.FeatureOutcome
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 637. A fillet that fails as it is made stays, its tool
 * open, its radius there to type over; Escape takes it away as if it was never made.
 */
@OptIn(ExperimentalTestApi::class)
class FailingToolStaysTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun filletTheTopEdge() {
        val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        val edge = Blends.edgesBetween(session.evaluation.bodies.getValue(BodyId("F1")), FaceName("F1.top"), FaceName("F1.side0")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
        assertTrue(workspace.runCommand(Commands.FILLET))
        assertTrue(session.openTool() is OpenTool.Operation, "the fillet open as a tool")
    }

    private fun ComposeUiTest.typeRadius(radius: String) {
        onNode(inInspector("Radius")).performTextReplacement(radius)
        onNode(inInspector("Radius")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
    }

    @Test
    fun aRadiusTooLargeKeepsTheToolOpenAndASmallerOneTypedNextIsMade() = uiTest {
        filletTheTopEdge()
        val fillet = session.part.features.last()
        setContent { App(workspace) }
        waitForIdle()
        typeRadius("300")
        assertEquals("300 mm", (session.part.feature(fillet.id).definition as BlendFeature).size, "the radius typed is kept")
        assertIs<FeatureOutcome.Failed>(session.evaluation.outcomes[fillet.id], "failing at 300 mm on a 40 mm block")
        assertTrue(session.openTool() is OpenTool.Operation, "Enter on a radius that cannot be made leaves the tool open")
        typeRadius("3")
        assertEquals("3 mm", (session.part.feature(fillet.id).definition as BlendFeature).size)
        assertTrue(session.evaluation.outcomes[fillet.id] !is FeatureOutcome.Failed, "made at 3 mm")
        assertNull(session.openTool(), "and Enter applied it")
    }

    /** A fillet that fails as it is made still has its radius take the keyboard: what is typed next is the radius. */
    @Test
    fun aFilletThatFailsAsMadeHasItsRadiusTakeTheKeyboard() = uiTest {
        setContent { App(workspace) }
        waitForIdle()
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val fillet = session.add("Fillet", BlendFeature(listOf(edge), "300 mm"))
        waitForIdle()
        assertIs<FeatureOutcome.Failed>(session.evaluation.outcomes[fillet], "300 mm cannot round a 40 mm block")
        assertTrue(session.openTool() is OpenTool.Operation, "its tool open")
        onNode(radiusField()).assertIsFocused()
        onNode(radiusField()).performTextInput("3")
        onNode(radiusField()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("3 mm", (session.part.feature(fillet).definition as BlendFeature).size, "typed straight in")
        assertTrue(session.evaluation.outcomes[fillet] !is FeatureOutcome.Failed, "and made")
    }

    @Test
    fun escapeTakesAFailingFilletAwayAsIfNeverMade() = uiTest {
        val before = session.document
        filletTheTopEdge()
        setContent { App(workspace) }
        waitForIdle()
        typeRadius("300")
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(session.openTool(), "the tool closed")
        assertEquals(before.parts.single().features, session.document.parts.single().features, "no fillet left")
        assertEquals(before, session.document, "and the document is as it was before the fillet")
    }

    /** A failed feature can be opened for editing, and its edges changed to fix it. */
    @Test
    fun aFailedFilletOpensForEditingEveryWayAndItsFixesStartWithEdit() {
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        val failed = Session(session.part.adding("round", BlendFeature(listOf(edge), "300 mm")).first, "block")
        val round = failed.part.features.last().id
        assertIs<FeatureOutcome.Failed>(failed.evaluation.outcomes[round])
        // As a double click, Enter or Edit on its menu opens it.
        val open = assertNotNull(opening(failed, Selection.Feature(round)), "a failed feature opens like any other")
        open()
        assertEquals(round, failed.view.operation, "in its own edit context, its edges there to pick")
        failed.cancelTool()
        val fixes = failed.failures().single { it.feature == round }.fixes.map { it.label }
        assertEquals(LARGEST, fixes.first(), "the likeliest fix first: $fixes")
        assertTrue("Edit round" in fixes && "Delete round" in fixes && "Suppress round" in fixes, "Edit, Suppress and Delete: $fixes")
        assertEquals(fixes.distinct(), fixes, "each once")
        failed.failures().single { it.feature == round }.fixes.single { it.label == "Edit round" }.apply()
        assertEquals(round, failed.view.operation, "Edit opens it")
        assertEquals(Opening(round, SizeField.RADIUS), failed.view.opening, "with its radius open to type over")
        failed.cancelTool()
        // Edges picked alone take in the edges they run on into smoothly in a click (report 637).
        failed.failures().single { it.feature == round }.fixes.single { it.label == INCLUDE_TANGENT }.apply()
        assertTrue((failed.part.feature(round).definition as BlendFeature).chain, "the tangent edges included")
    }
}

private fun radiusField() = androidx.compose.ui.test.hasTestTag("$NUMBER_FIELD:Radius") and androidx.compose.ui.test.isFocused()

private fun inInspector(label: String) = androidx.compose.ui.test.hasTestTag("$NUMBER_FIELD:$label") and
    !androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(SIZE_EDITOR))
