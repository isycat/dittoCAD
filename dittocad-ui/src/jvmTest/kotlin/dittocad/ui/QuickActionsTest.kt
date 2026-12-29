package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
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
        typedIn(hasTestTag(QUICK_ACTION_ADD)).performTextInput("Mine")
        waitForIdle()
        onNode(hasText("Mine") and hasAnyAncestor(hasTestTag(QUICK_LIST_FOUND))).performClick()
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
        assertEquals(
            listOf(1, 1, 0),
            listOf("1", "2", "3").map { onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes().size },
        )
        onNode(paletteField()).performKeyInput { pressKey(Key.Two) }
        waitForIdle()
        assertEquals(1, workspace.paletteList, "2 opens the quick list, the second quick action")
    }
}
