package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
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
        settingsSearch().performClick()
        settingsSearch().assertIsFocused()
        val open = workspace.documents.size
        mainClock.autoAdvance = false
        workspace.closeSettings()
        mainClock.advanceTimeByFrame()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.N) } }
        assertEquals(open + 1, workspace.documents.size, "Ctrl+N pressed the frame the search went made a document")
    }

    /**
     * Over a document of the host's, a dialog is drawn beside the document, not in it: the dialog's own field has the
     * keyboard while it is open, and the document has it again in the very frame it goes, or every key would be dead.
     */
    @Test
    fun aDialogOverAHostsDocumentLeavesTheKeyboardWithIt() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent {
            DittoLocals(workspace) {
                Box {
                    DittoKeyed(workspace, Modifier, hosted = true) { Box(Modifier.size(10.dp)) }
                    Box(Modifier.onFocusChanged { workspace.keysInLayer = it.hasFocus }) { DittoLayers(workspace) }
                }
            }
        }
        waitForIdle()
        onNodeWithTag(APP_ROOT).assertIsFocused()
        workspace.git.pendingDialog = GitDialogState.NewBranch(startPoint = null)
        waitForIdle()
        onNode(hasSetTextAction() and isFocused()).assertExists()
        mainClock.autoAdvance = false
        workspace.git.pendingDialog = null
        mainClock.advanceTimeByFrame()
        onNodeWithTag(APP_ROOT).assertIsFocused()
    }
}
