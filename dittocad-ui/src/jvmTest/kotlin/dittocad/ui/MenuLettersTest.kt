package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Report 525: a menu's rows answer to letters that come from the labels as shown, so a translated menu brings its own
 * keys; the right button's menu runs a row by its underlined letter (docs/ux-standards.md §4).
 */
@OptIn(ExperimentalTestApi::class)
class MenuLettersTest {
    private fun letters(labels: List<String>) = mnemonicsOf(labels).mapIndexed { row, at -> at?.let { labels[row][it] } }

    @Test
    fun eachRowTakesTheFirstFreeLetterOfAWordThenOfItself() {
        assertEquals(listOf('F', 'N', 'A', 'c', 's'), letters(listOf("Frame all", "New sketch", "Add box", "Add cylinder", "Add sphere")))
        assertEquals(listOf('A', 'd', 'x'), letters(listOf("Add", "Add", "Ax")), "past the words' first letters, the label's own")
        assertEquals(listOf('A', null), letters(listOf("A", "a")), "none where every letter is taken")
    }

    /** The same menu in German has German keys, with nothing marked by hand. */
    @Test
    fun aTranslatedMenuHasTheKeysOfItsOwnWords() {
        assertEquals(listOf('A', 'Z', 'Ü', 'S'), letters(listOf("Alles zeigen", "Zylinder hinzufügen", "Überall", "Skizze")))
        assertEquals("&Alles zeigen", markedAt("Alles zeigen", 0))
        assertEquals("Ne&ver", markedAt("Never", 2))
    }

    @Test
    fun aLetterPressedWhileTheRightButtonsMenuIsOpenRunsItsRow() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        waitForIdle()
        val rows = menuGroups(workspace).flatten()
        val titles = rows.map { it.lookIn(workspace).title }
        val box = rows.indexOfFirst { it.id == Commands.ADD_BOX }
        val letter = titles[box][checkNotNull(mnemonicsOf(titles)[box])].uppercaseChar()
        onNodeWithContentDescription("model view").performMouseInput { click(Offset(4f, 4f), MouseButton.Secondary) }
        waitForIdle()
        onNodeWithText("Add box").assertExists()
        val before = session.part.features.size
        onNodeWithText("Add box").performKeyInput { pressKey(Key(java.awt.event.KeyEvent.getExtendedKeyCodeForChar(letter.code))) }
        waitForIdle()
        onNodeWithText("Add box").assertDoesNotExist()
        assertEquals(before + 1, session.part.features.size, "$letter ran Add box")
    }

    @Test
    fun aLetterPressedWhileTheTitleBarsMenuIsOpenRunsItsRow() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        waitForIdle()
        val titles = Commands.MENU.flatten().map { id -> workspace.commands.first { it.id == id }.lookIn(workspace).title }
        // The first of the solids to add that has a letter left, of the menu's thirty rows.
        val letters = mnemonicsOf(titles)
        val row = listOf(Commands.ADD_BOX, Commands.ADD_CYLINDER, Commands.ADD_SPHERE, Commands.ADD_POINT)
            .map { Commands.MENU.flatten().indexOf(it) }.first { letters[it] != null }
        val letter = titles[row][checkNotNull(letters[row])].uppercaseChar()
        onNodeWithContentDescription("Menu").performClick()
        waitForIdle()
        val before = session.part.features.size
        onNodeWithText(titles[row]).performKeyInput { pressKey(Key(java.awt.event.KeyEvent.getExtendedKeyCodeForChar(letter.code))) }
        waitForIdle()
        onNodeWithText(titles[row]).assertDoesNotExist()
        assertEquals(before + 1, session.part.features.size, "$letter ran ${titles[row]}")
    }

    @Test
    fun aDialogsAnswerIsGivenByItsUnderlinedLetter() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { App(workspace) }
        workspace.quitting = true
        waitForIdle()
        // "Quit without saving" takes Q, "Cancel" C: C cancels, as a click on it does.
        onNodeWithTag(CONFIRMATION).performKeyInput { pressKey(Key.C) }
        waitForIdle()
        assertFalse(workspace.quitting, "C gave Cancel")
        onNodeWithTag(CONFIRMATION).assertDoesNotExist()
    }
}
