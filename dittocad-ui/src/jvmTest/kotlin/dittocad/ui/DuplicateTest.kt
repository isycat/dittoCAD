package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ctrl+D duplicates what is picked as one undo step, leaving the clipboard alone (report 342, the standard-UX audit). */
@OptIn(ExperimentalTestApi::class)
class DuplicateTest {
    @Test
    fun ctrlDDuplicatesAnElementWithAllItHoldsAsOneUndoStep() = runComposeUiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        setContent { App(workspace) }
        val boss = bracket.part.elements.single()
        val before = bracket.part
        bracket.view.select(Selection.Element(boss.id))
        waitForIdle()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.D) } }
        waitForIdle()
        val made = bracket.part.elements.single { it.id != boss.id }
        assertEquals(Selection.Element(made.id), bracket.view.selection, "the copy is picked")
        assertEquals(2, bracket.part.features.count { it.element == made.id }, "with the disc and the bore")
        assertNull(workspace.copied, "the clipboard is left alone")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(before, bracket.part, "one undo")
    }

    @Test
    fun duplicateIsOnAPickedThingsMenu() {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        bracket.view.select(Selection.Element(bracket.part.elements.single().id))
        assertTrue(Commands.DUPLICATE in menuGroups(workspace).flatten().map { it.id })
    }
}
