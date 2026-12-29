package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What Escape, the right button and a click on nothing do with a tool open, and that every button has a name. */
@OptIn(ExperimentalTestApi::class)
class ToolGesturesTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun chamfering(then: ComposeUiTest.() -> Unit) = uiTest {
        val top = session.evaluation.solids.getValue(BodyId("F1")).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        assertTrue(workspace.runCommand(Commands.CHAMFER))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertNotNull(session.openTool())
        then()
    }

    private fun ComposeUiTest.clicksNothing(button: MouseButton) {
        val view = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot
        // Below the view cube and beside every panel, away from the model in the middle.
        onAllNodes(isRoot())[0].performMouseInput { click(Offset(view.center.x, view.top + 6f), button) }
        waitForIdle()
    }

    private fun ComposeUiTest.presses(key: Key) {
        onAllNodes(isRoot())[0].performKeyInput { pressKey(key) }
        waitForIdle()
    }

    @Test
    fun escapeGoesBackOneStepForEachPress() = chamfering {
        val part = session.part
        clicksNothing(MouseButton.Secondary)
        assertTrue(onAllNodesWithText("Add box").fetchSemanticsNodes().isNotEmpty() || menuOpen(), "a menu over the tool")
        presses(Key.Escape)
        assertNotNull(session.openTool(), "the first closes the menu alone")
        assertEquals(part, session.part)
        var presses = 0
        while (session.openTool() != null && presses < 3) {
            presses(Key.Escape)
            presses++
        }
        assertNull(session.openTool(), "then the tool")
        assertTrue(session.part.features.none { it.definition is BlendFeature }, "nothing of it stays")
    }

    private fun ComposeUiTest.menuOpen() = onAllNodes(isRoot()).fetchSemanticsNodes().size > 1

    @Test
    fun aRightClickOnNothingKeepsTheTool() = chamfering {
        val part = session.part
        clicksNothing(MouseButton.Secondary)
        assertNotNull(session.openTool())
        assertEquals(part, session.part)
    }

    @Test
    fun aClickOnNothingAppliesTheOperation() = chamfering {
        clicksNothing(MouseButton.Primary)
        assertNull(session.openTool(), "applied")
        assertTrue(session.part.features.any { it.definition is BlendFeature }, "and kept")
    }

    @Test
    fun everyButtonHasAName() = uiTest {
        session.view.select(Selection.Feature(session.part.features.first().id))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val nameless = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() &&
                node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
                SemanticsActions.SetText !in node.config
        }
        assertEquals(
            emptyList(),
            nameless.map { "${it.config.getOrNull(SemanticsProperties.TestTag)} at ${it.boundsInRoot}" },
        )
    }
}
