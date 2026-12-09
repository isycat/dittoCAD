package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The settings are searched from a box at their top that takes the keyboard as they open: what is typed shows the
 * settings it finds on every page, by their names, their headings and other words for them, and Escape empties it
 * (docs/ux-standards.md, "Settings are searched").
 */
@OptIn(ExperimentalTestApi::class)
class SettingsSearchTest {
    @Test
    fun whatIsTypedShowsTheSettingsItFindsOnEveryPage() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { PreferencesPages(workspace) } }
        waitForIdle()
        onNodeWithTag(SETTINGS_SEARCH).assertIsFocused()
        onNodeWithText("Grid").assertExists()
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("orbit")
        waitForIdle()
        onNodeWithText(ORBIT_TITLE).assertExists()
        onAllNodesWithText("Grid").assertCountEquals(0)
        onNodeWithTag(SETTINGS_SEARCH).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("frame all")
        waitForIdle()
        assertEquals(1, onAllNodesWithTag(KEY_ROW).fetchSemanticsNodes().size, "a command's keys are found from any page")
        onAllNodesWithText(ORBIT_TITLE).assertCountEquals(0)
        onNodeWithTag(SETTINGS_SEARCH).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("Grid").assertExists()
        assertEquals(0, onAllNodesWithTag(KEY_ROW).fetchSemanticsNodes().size, "emptied, the page shows as it was")
    }

    @Test
    fun aSettingIsFoundByItsHeadingAndByOtherWordsForIt() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { PreferencesPages(workspace) } }
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("antialiasing")
        waitForIdle()
        onNodeWithText(SMOOTHING_TITLE).assertExists()
        onAllNodesWithText(ORBIT_TITLE).assertCountEquals(0)
        onNodeWithTag(SETTINGS_SEARCH).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("modelling")
        waitForIdle()
        onNodeWithText("Hold time").assertExists()
        onNodeWithText("Line tool repeats").assertExists()
        onAllNodesWithText(SMOOTHING_TITLE).assertCountEquals(0)
    }

    /** A value typed into a box shows only where the search finds it, as every other setting does. */
    @Test
    fun aValueBoxShowsOnlyWhereTheSearchFindsIt() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { PreferencesPages(workspace) } }
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("check for overlaps")
        waitForIdle()
        onAllNodesWithTag("$NUMBER_FIELD:Within").assertCountEquals(0)
        onNodeWithTag(SETTINGS_SEARCH).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("ortho")
        waitForIdle()
        onAllNodesWithTag("$NUMBER_FIELD:Within").assertCountEquals(1)
        onNodeWithText("Within").assertExists()
    }

    /** Found by its page's name, the quick actions show in the one column of what is found, not a second scrolling one. */
    @Test
    fun theQuickActionsFoundShowAmongTheOtherSettings() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { PreferencesPages(workspace) } }
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("a")
        waitForIdle()
        onNodeWithTag(QUICK_ACTION_ADD).assertExists()
        onNodeWithTag(SETTINGS_SEARCH).performTextInput("dd box")
        waitForIdle()
        assertTrue(onAllNodesWithTag(KEY_ROW).fetchSemanticsNodes().isNotEmpty(), "Add box's keys are found")
    }

    @Test
    fun aSearchFindsEveryWordItIsGivenInAnyCase() {
        assertTrue(finds("ORBIT sp", "Orbit speed", "3D mouse"))
        assertTrue(finds("spacemouse", "Orbit speed", "3D mouse"))
        assertTrue(!finds("orbit grid", "Orbit speed", "3D mouse"))
        assertTrue(finds("  ", "anything"))
    }
}
