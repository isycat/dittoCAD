package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import com.isycat.editormodule.frame.HOST_MENU_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
        setContent { DittoScreen(workspace) }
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
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithContentDescription("The menu", substring = true).performClick()
        waitForIdle()
        // The rows as the menu shows them, in order, and the letters it gives them.
        val rows = onAllNodes(
            SemanticsMatcher("a row of the menu") {
                it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("$HOST_MENU_TAG:") ==
                    true
            },
        )
            .fetchSemanticsNodes().sortedBy { it.config[SemanticsProperties.TestTag].substringAfter(':').toInt() }
            .map { it.config[SemanticsProperties.Text].first().text }
        val letters = toolkit.ui.menuLetters(rows)
        assertEquals(letters, mnemonicsOf(rows), "the host's menu gives the letters dittoCAD's menus give")
        val row = rows.indexOfFirst { it.startsWith("New") }.also { check(it >= 0) { "no New in $rows" } }
        val letter = rows[row][checkNotNull(letters[row])].uppercaseChar()
        onNodeWithTag("$HOST_MENU_TAG:$row").performKeyInput {
            pressKey(Key(java.awt.event.KeyEvent.getExtendedKeyCodeForChar(letter.code)))
        }
        waitForIdle()
        onNodeWithTag("$HOST_MENU_TAG:$row").assertDoesNotExist()
        // New shows the start, where a new part or drawing begins.
        assertEquals(Tab.Start, workspace.shown, "$letter ran New")
        assertTrue(session in workspace.documents)
    }

    @Test
    fun aDialogsAnswerIsGivenByItsUnderlinedLetter() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoScreen(workspace) }
        workspace.quitting = true
        waitForIdle()
        // "Quit without saving" takes Q, "Cancel" C: C cancels, as a click on it does.
        onNodeWithTag(CONFIRMATION).performKeyInput { pressKey(Key.C) }
        waitForIdle()
        assertFalse(workspace.quitting, "C gave Cancel")
        onNodeWithTag(CONFIRMATION).assertDoesNotExist()
    }
}
