package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import dittocad.model.document.ElementId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The standard keys do what every desktop program's do, pressed on the window, for whatever is selected (the standard-UX
 * audit, docs/interface-design.md "Standard behaviour everywhere"): F2 renames, Enter opens, Escape backs out, Delete
 * deletes as one undo step, Ctrl+Z and Ctrl+Y undo and redo it.
 */
@OptIn(ExperimentalTestApi::class)
class StandardKeysTest {
    private val boss = ElementId("E1")

    @Test
    fun theStandardKeysActOnWhatIsSelected() = runComposeUiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        setContent { App(workspace) }
        val window = onNodeWithTag(APP_ROOT)
        fun press(key: Key) {
            window.performKeyInput { pressKey(key) }
            waitForIdle()
        }
        bracket.view.select(Selection.Element(boss))
        waitForIdle()
        press(Key.F2)
        assertEquals(Selection.Element(boss), bracket.view.renaming, "F2 renames what is selected")
        bracket.view.renaming = null
        bracket.view.select(Selection.Element(boss))
        press(Key.Enter)
        assertEquals(boss, bracket.view.editing, "Enter opens it")
        press(Key.Escape)
        press(Key.Escape)
        assertNull(bracket.view.editing, "Escape backs out of it")
        bracket.view.select(Selection.Element(boss))
        waitForIdle()
        press(Key.Delete)
        assertTrue(bracket.part.elements.none { it.id == boss }, "Delete deletes it")
        window.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        waitForIdle()
        assertTrue(bracket.part.elements.any { it.id == boss }, "Ctrl+Z brings it back in one step")
        window.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Y) } }
        waitForIdle()
        assertTrue(bracket.part.elements.none { it.id == boss }, "Ctrl+Y takes it away again")
    }
}
