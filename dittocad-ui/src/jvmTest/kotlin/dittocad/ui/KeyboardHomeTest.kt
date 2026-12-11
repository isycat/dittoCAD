package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A field that has the keyboard and goes, as the settings' search does when its tab is closed, leaves the keyboard with
 * the window at once: the next key reaches the keymap even before another frame is drawn. It was left with nothing for
 * a frame, and a key pressed then, as Ctrl+S just after a file opened over a value box, did nothing.
 */
@OptIn(ExperimentalTestApi::class)
class KeyboardHomeTest {
    @Test
    fun aKeyPressedAsAFieldWithTheKeyboardGoesReachesTheKeymap() = uiTest {
        // With the files a desktop gives it, as New makes a part where the platform keeps parts as files.
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences(), DesktopFiles())
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag(SETTINGS_SEARCH).assertIsFocused()
        val open = workspace.documents.size
        mainClock.autoAdvance = false
        workspace.closeSettings()
        mainClock.advanceTimeByFrame()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.N) } }
        assertEquals(open + 1, workspace.documents.size, "Ctrl+N pressed the frame the search went made a document")
    }
}
