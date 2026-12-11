package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Escape closes the newest popup wherever the keyboard is, in the popup or still in the window (report 328). */
@OptIn(ExperimentalTestApi::class)
class PopupEscapeTest {
    @Test
    fun escapeOnTheWindowClosesTheCommandsPaletteAndThenTheQuestionUnderIt() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoScreen(workspace) }
        workspace.closing = Tab.Part(checkNotNull(workspace.front))
        waitForIdle()
        workspace.paletteOpen = true
        waitForIdle()
        onNodeWithTag(COMMAND_PALETTE_FIELD).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertFalse(workspace.paletteOpen, "the newest goes first")
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(null, workspace.closing, "then the one under it")
    }
}
