package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
import com.isycat.compose.components.QUICK_NUMBER
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Quick actions are made in the settings, a quick list among them, kept between runs, and stand numbered at the top of
 * the command palette while nothing is typed: a number pressed there runs its action (docs/ux-standards.md, "Quick
 * actions").
 */
@OptIn(ExperimentalTestApi::class)
class QuickActionsTest {
    @Test
    fun aQuickListIsAddedInTheSettingsAndItsNumberOpensItFromThePalette() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        workspace.quickLists.add("Mine")
        workspace.quickActions.add(Commands.FRAME_ALL)
        setContent { DittoTheme { PreferencesPages(workspace) } }
        onNodeWithText(QUICK_ACTIONS).performClick()
        onNodeWithTag(QUICK_ACTION_ADD).performTextInput("Mine")
        waitForIdle()
        onAllNodesWithTag(QUICK_LIST_FOUND)[0].assertTextEquals("Mine").performClick()
        assertEquals(listOf(Commands.FRAME_ALL, QuickLists.commandOf(1)), workspace.quickActions.commands)
        assertEquals(workspace.quickActions.commands, QuickActions(preferences).commands, "kept between runs")
    }

    @Test
    fun thePalettesRowsStandInOnePlaceWithAndWithoutQuickActions() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences())
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        val left = { onAllNodesWithText("New document", useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot.left }
        val without = left()
        workspace.quickActions.add(Commands.FRAME_ALL)
        waitForIdle()
        assertEquals(without, left())
    }

    @Test
    fun withNothingTypedTheQuickActionsStandNumberedFirstAndANumberRunsOne() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences())
        workspace.quickLists.add("Mine")
        workspace.quickActions.add(Commands.FRAME_ALL)
        workspace.quickActions.add(QuickLists.commandOf(1))
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        assertEquals(2, (0..9).sumOf { onAllNodesWithTag("$QUICK_NUMBER:$it", useUnmergedTree = true).fetchSemanticsNodes().size })
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Two) }
        waitForIdle()
        assertEquals(1, workspace.paletteList, "2 opens the quick list, the second quick action")
    }
}
