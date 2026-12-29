package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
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
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val rows = onAllNodes(hasTestTag(PART_ROW))
        val p1 = session.document.parts.first().id
        rows[0].performMouseInput { click() }
        mainClock.advanceTimeBy(SLOW)
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.F2) }
        waitForIdle()
        // Typed over the name, as a keyboard types it, then Enter.
        onNode(typedInto(ROW_RENAME)).performTextInput("walked")
        onNode(typedInto(ROW_RENAME)).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("walked", session.document.part(p1).name)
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
        assertEquals(null, session.view.renaming, "another row picked ends the rename")
        assertEquals(false, workspace.keysOwned, "and the keyboard is the window's again")
        // A plain click on the first row then picks it alone.
        rows[0].performMouseInput { click() }
        mainClock.advanceTimeBy(SLOW)
        waitForIdle()
        assertEquals(Selection.Part(p1), session.view.selection)
    }

    private fun twoParts() = Session(Part(), "doc").apply {
        add("left", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
        addPart()
        add("right", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
        view.enterPart(null)
    }

    @Test
    fun anotherRowPickedWhileANameIsTypedEndsItTakingNothingUntyped() = uiTest {
        val session = twoParts()
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        val (p1, p2) = session.document.parts.map { it.id }
        session.view.select(Selection.Part(p1))
        session.view.renaming = Selection.Part(p1)
        waitForIdle()
        session.view.select(Selection.Rows(listOf(Selection.Part(p1), Selection.Part(p2))))
        waitForIdle()
        assertEquals(null, session.view.renaming, "the name field closed")
        assertEquals("Part 1", session.document.part(p1).name, "nothing renamed")
        assertEquals(false, workspace.keysOwned, "the keyboard is the window's again")
    }

    @Test
    fun aNameFieldStartsFromTheNameAsItIsNowAndTakesOnlyWhatWasTyped() = uiTest {
        val session = twoParts()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val p1 = session.document.parts.first().id
        session.view.select(Selection.Part(p1))
        session.view.renaming = Selection.Part(p1)
        waitForIdle()
        // The name changes under the open field, as an undo changes it.
        session.renamePart(p1, "Changed")
        waitForIdle()
        onNode(typedInto(ROW_RENAME)).assertTextEquals("Changed")
        onNode(typedInto(ROW_RENAME)).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("Changed", session.document.part(p1).name, "Enter with nothing typed renames nothing")
    }

    private companion object {
        // Long after a click, as a slow second one comes.
        const val SLOW = 1000L
    }
}
