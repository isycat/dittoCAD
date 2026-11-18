package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A rename undone stays undone: the row picked again, held to a slow second click that opens its name field, and
 * another row then clicked with Ctrl, picks both rows and renames nothing (the off-screen window saw the rename come
 * back there once).
 */
@OptIn(ExperimentalTestApi::class)
class RenameUndoneThenPickTest {
    @Test
    fun aRenameUndoneDoesNotComeBackWhenTheRowIsPickedAgainAndAnotherAddedWithCtrl() = uiTest {
        val session = Session(Part(), "doc").apply {
            add("left", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
            addPart()
            add("right", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
            view.enterPart(null)
        }
        setContent { App(Workspace(session)) }
        waitForIdle()
        val rows = onAllNodes(hasTestTag(PART_ROW))
        val p1 = session.document.parts.first().id
        rows[0].performMouseInput { click() }
        mainClock.advanceTimeBy(SLOW)
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.F2) }
        waitForIdle()
        onNodeWithTag(ROW_RENAME).performTextReplacement("Walked")
        onNodeWithTag(ROW_RENAME).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("Walked", session.document.part(p1).name)
        session.undo()
        waitForIdle()
        assertEquals("Part 1", session.document.part(p1).name)
        rows[0].performMouseInput { click() }
        mainClock.advanceTimeBy(SLOW)
        waitForIdle()
        onRoot().performKeyInput { keyDown(Key.CtrlLeft) }
        rows[1].performMouseInput { click() }
        onRoot().performKeyInput { keyUp(Key.CtrlLeft) }
        mainClock.advanceTimeBy(SLOW)
        waitForIdle()
        assertEquals(2, (session.view.selection as Selection.Rows).rows.size, "both rows picked")
        assertEquals("Part 1", session.document.part(p1).name, "the rename undone stays undone")
    }

    private companion object {
        // Long after a click, as a slow second one comes.
        const val SLOW = 1000L
    }
}
