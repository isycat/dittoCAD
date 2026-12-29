package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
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
    /** The first text shown in [node], its own or one inside it. */
    private fun textIn(node: SemanticsNode): String? {
        val own = node.config.getOrElseNullable(SemanticsProperties.Text) { null }?.firstOrNull()?.text
        return own ?: node.children.firstNotNullOfOrNull(::textIn)
    }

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
        // With the files a desktop gives it, as New makes a part where the platform keeps parts as files.
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences(), DesktopFiles())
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
            // A row that can't be run now holds its text in a node of its own.
            useUnmergedTree = true,
        )
            .fetchSemanticsNodes().sortedBy { it.config[SemanticsProperties.TestTag].substringAfter(':').toInt() }
            .map { row -> checkNotNull(textIn(row)) { "a row without text" } }
        val letters = toolkit.ui.menuLetters(rows)
        // The host's own file commands and Preferences, and dittoCAD's beside them, each once.
        listOf("New file", "Open…", "Save", "Save as…", "Close", "Export…", "Preferences").forEach {
            assertEquals(1, rows.count { row -> row == it }, "$it once in $rows")
        }
        assertTrue(rows.indexOf("Close") < rows.indexOf("Export…"), "dittoCAD's after the host's files: $rows")
        assertTrue("Settings" !in rows, "the host's Preferences are dittoCAD's settings: $rows")
        assertEquals(letters, mnemonicsOf(rows), "the host's menu gives the letters dittoCAD's menus give")
        val row = rows.indexOfFirst { it.startsWith("New") }.also { check(it >= 0) { "no New in $rows" } }
        val letter = rows[row][checkNotNull(letters[row])].uppercaseChar()
        val before = workspace.documents.size
        onNodeWithTag("$HOST_MENU_TAG:$row").performKeyInput {
            pressKey(Key(java.awt.event.KeyEvent.getExtendedKeyCodeForChar(letter.code)))
        }
        waitForIdle()
        onNodeWithTag("$HOST_MENU_TAG:$row").assertDoesNotExist()
        // New makes a new part, in front.
        assertEquals(before + 1, workspace.documents.size, "$letter ran New")
        assertTrue(session in workspace.documents)
        assertEquals<Tab>(Tab.Part(workspace.documents.last()), workspace.shown)
    }

    @Test
    fun aDialogIsAnsweredByEnterAndEscapeAlone() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoScreen(workspace) }
        workspace.closing = Tab.Part(checkNotNull(workspace.front))
        waitForIdle()
        onNodeWithTag(CONFIRMATION).performKeyInput { pressKey(Key.C) }
        waitForIdle()
        onNodeWithTag(CONFIRMATION).assertExists()
        onNodeWithTag(CONFIRMATION).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(null, workspace.closing, "Escape gave Cancel")
        onNodeWithTag(CONFIRMATION).assertDoesNotExist()
    }
}
