package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
