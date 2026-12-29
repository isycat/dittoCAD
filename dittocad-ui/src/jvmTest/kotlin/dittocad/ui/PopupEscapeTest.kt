package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Escape closes the newest popup wherever the keyboard is, in the popup or still in the window (report 328). */
@OptIn(ExperimentalTestApi::class)
class PopupEscapeTest {
    @Test
    fun escapeOnTheWindowClosesTheCommandsPaletteAndAQuestion() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        onNode(paletteField()).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertFalse(workspace.paletteOpen, "the palette goes")
        workspace.closing = Tab.Part(checkNotNull(workspace.front))
        waitForIdle()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(null, workspace.closing, "the question goes")
    }
}
