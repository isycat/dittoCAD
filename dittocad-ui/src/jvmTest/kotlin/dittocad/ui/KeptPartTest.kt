package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A part's document is kept composed behind the start page (PERF-18): shown again, its screen is not composed anew. Kept
 * behind, it never takes the keyboard from what shows, and it has it again as it shows.
 */
@OptIn(ExperimentalTestApi::class)
class KeptPartTest {
    @Test
    fun aPartKeptBehindTheStartPageLeavesItTheKeyboardAndTakesItBack() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences(), DesktopFiles())
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val part = workspace.shown
        assertTrue(part is Tab.Part)
        onNodeWithTag(APP_ROOT).assertIsFocused()
        runOnIdle { workspace.openStart() }
        waitForIdle()
        // One window content told to the semantics: the start page's, which has the keyboard.
        onNode(isFocused()).assertExists()
        onNodeWithTag(STATUS_LINE).assertDoesNotExist()
        runOnIdle { workspace.open(part) }
        waitForIdle()
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(STATUS_LINE).assertExists()
    }
}
