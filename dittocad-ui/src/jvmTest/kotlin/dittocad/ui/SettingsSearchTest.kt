package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The settings are searched from the one box over Preferences' pages, the host's: what is typed shows the settings it
 * finds on every page, by their names, their headings and other words for them, and Escape empties it
 * (docs/ux-standards.md, "Settings are searched").
 */
@OptIn(ExperimentalTestApi::class)
class SettingsSearchTest {
    private fun ComposeUiTest.preferences() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { PreferencesPages(workspace) } }
        waitForIdle()
    }

    private fun ComposeUiTest.search(text: String) {
        settingsSearch().performTextReplacement(text)
        waitForIdle()
    }

    @Test
    fun whatIsTypedShowsTheSettingsItFindsOnEveryPage() = uiTest {
        preferences()
        onNodeWithText("Grid").assertExists()
        search("orbit")
        onNodeWithText(ORBIT_TITLE).assertExists()
        onAllNodesWithText("Grid").assertCountEquals(0)
        settingsSearch().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithText("Grid").assertExists()
    }

    @Test
    fun aSettingIsFoundByItsHeadingAndByOtherWordsForIt() = uiTest {
        preferences()
        search("antialiasing")
        onNodeWithText(SMOOTHING_TITLE).assertExists()
        onAllNodesWithText(ORBIT_TITLE).assertCountEquals(0)
        search("modelling")
        onNodeWithText("Hold time").assertExists()
        onNodeWithText("Line tool repeats").assertExists()
        onAllNodesWithText(SMOOTHING_TITLE).assertCountEquals(0)
        search("floor")
        onNodeWithText("Grid").assertExists()
        onNodeWithText("Grid opacity").assertExists()
    }

    /** A value typed into a box shows only where the search finds it, as every other setting does. */
    @Test
    fun aValueBoxShowsOnlyWhereTheSearchFindsIt() = uiTest {
        preferences()
        search("check for overlaps")
        onAllNodesWithTag("$NUMBER_FIELD:Within").assertCountEquals(0)
        search("ortho")
        onAllNodesWithTag("$NUMBER_FIELD:Within").assertCountEquals(1)
    }

    /** The quick actions and a quicklist are found by the page's name, and changed where they are found. */
    @Test
    fun theQuickActionsAreFoundAndChangedInPlace() = uiTest {
        preferences()
        search(QUICK_ACTIONS)
        onNodeWithTag(QUICK_ACTION_ADD).assertExists()
    }

    /** One box searches Preferences: dittoCAD's pages add none of their own. */
    @Test
    fun onlyOneBoxSearchesTheSettings() = uiTest {
        preferences()
        val searches = SemanticsMatcher("a search") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Search") }
        } and hasSetTextAction()
        assertEquals(1, onAllNodes(searches).fetchSemanticsNodes().size)
    }

    @Test
    fun aSearchFindsEveryWordItIsGivenInAnyCase() {
        assertTrue(finds("ORBIT sp", "Orbit speed", "3D mouse"))
        assertTrue(finds("spacemouse", "Orbit speed", "3D mouse"))
        assertTrue(!finds("orbit grid", "Orbit speed", "3D mouse"))
        assertTrue(finds("  ", "anything"))
    }
}
