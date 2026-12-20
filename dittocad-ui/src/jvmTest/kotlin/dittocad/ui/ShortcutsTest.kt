package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression case 585: shortcuts reach the keymap whatever has the keyboard, and a click never leaves a control holding it
 * (Ctrl+Space opened a document after a cancelled click there).
 */
@OptIn(ExperimentalTestApi::class)
class ShortcutsTest {
    private fun ComposeUiTest.press(held: List<Key>, key: Key) = onRoot().performKeyInput {
        held.forEach { keyDown(it) }
        pressKey(key)
        held.reversed().forEach { keyUp(it) }
    }

    @Test
    fun aCancelledClickOnACardLeavesNothingForCtrlSpaceToPress() = uiTest {
        val workspace = Workspace()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        // Pressed on the sample's card, moved off it and let go: no click, and nothing keeps the keyboard.
        onNode(hasText("Sample model")).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(0f, 400f))
            release()
        }
        waitForIdle()
        press(listOf(Key.CtrlLeft), Key.Spacebar)
        waitForIdle()
        assertTrue(workspace.paletteOpen, "Ctrl+Space opened the palette")
        assertEquals(listOf<Tab>(Tab.Start), workspace.tabs, "and opened no document")
    }

    @Test
    fun ctrlSpaceOpensThePaletteAfterARowOrAButtonWasClicked() = uiTest {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(hasTestTag(VOLUME_ROW) and hasText("plate")).performClick()
        waitForIdle()
        press(listOf(Key.CtrlLeft), Key.Spacebar)
        waitForIdle()
        assertTrue(workspace.paletteOpen, "after a row was clicked")
    }

    @Test
    fun ctrlTabGoesToTheTabUsedBeforeAndCtrlAltLeftBackThroughSelections() = uiTest {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        workspace.openStart()
        waitForIdle()
        press(listOf(Key.CtrlLeft), Key.Tab)
        waitForIdle()
        assertEquals(Tab.Part(session), workspace.shown, "Ctrl+Tab: back to the document used before")
        press(listOf(Key.CtrlLeft), Key.Tab)
        waitForIdle()
        assertEquals(Tab.Start, workspace.shown, "and again to the start page")
        workspace.open(Tab.Part(session))
        waitForIdle()
        val plate = Selection.Feature(session.part.features.first().id)
        session.view.select(plate)
        session.view.select(Selection.Empty)
        press(listOf(Key.CtrlLeft, Key.AltLeft), Key.DirectionLeft)
        waitForIdle()
        assertEquals(plate, session.view.selection, "Ctrl+Alt+Left: the selection before")
    }
}
