package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the window shows of the sample model, driven as a user would, off-screen. */
@OptIn(ExperimentalTestApi::class)
class WindowContentTest {
    private fun workspace() = Workspace(Session(SampleModel.document(), SampleModel.TITLE))

    @Test
    fun theWindowShowsTheDocumentTabFeaturesInEvaluationOrderAndWhyEachBodyIsCut() = runComposeUiTest {
        setContent { App(workspace()) }
        onNodeWithText(SampleModel.TITLE).assertExists()
        val names = onAllNodesWithTag(FEATURE_ROW).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].first().text }
        assertEquals(listOf("plate", "block", "through hole"), names, "the features are listed in evaluation order")
        onNodeWithText("cuts F1, F2/block").assertExists()
        onAllNodesWithText("overlaps").assertCountEquals(2)
        onNodeWithText("Model evaluated without problems").assertExists()
    }

    @Test
    fun theTitleBarSearchOpensThePaletteWithItsFieldFocusedAndEscapeClosesIt() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        onNodeWithText("Commands").performClick()
        assertTrue(workspace.paletteOpen)
        onNodeWithTag(COMMAND_PALETTE_FIELD).assertIsFocused()
        onNodeWithText("Frame all").assertExists()
        onNodeWithText("Ctrl+Z").assertExists()
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(!workspace.paletteOpen, "Escape closes the palette")
    }

    @Test
    fun aCommandRunFromThePaletteActsOnThePartInFront() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        workspace.paletteOpen = true
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("new part")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(2, workspace.sessions.size, "New part ran")
        assertTrue(!workspace.paletteOpen)
    }

    @Test
    fun theMenuListsTheCommandsWithTheirKeys() = runComposeUiTest {
        setContent { App(workspace()) }
        onNodeWithContentDescription("Menu").performClick()
        onNodeWithText("New part").assertExists()
        onNodeWithText("Ctrl+T").assertExists()
        onNodeWithText("Close tab").assertExists()
    }
}
