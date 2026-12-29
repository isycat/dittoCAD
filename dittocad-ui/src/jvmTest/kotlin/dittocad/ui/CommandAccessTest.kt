package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The brief: Ctrl+Space is a JetBrains-like searchable list of commands, what was used last first, and every key can
 * be changed.
 */
@OptIn(ExperimentalTestApi::class)
class CommandAccessTest {
    private val kept = RunPreferences()

    private fun workspace() = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences = kept)

    @Test
    fun aCommandRunFromThePaletteIsListedFirstNextTimeEvenInANewRun() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        workspace.paletteOpen = true
        waitForIdle()
        val place = { paletteCommands(workspace).indexOfFirst { it.id == Commands.FRAME_ALL } }
        val before = place()
        onNode(paletteField()).performTextInput("Frame all")
        onNode(paletteField()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        workspace.paletteOpen = true
        waitForIdle()
        onNodeWithText("Frame all").assertExists()
        assertTrue(place() < before, "listed before where it stood: ${place()} after $before")
        assertEquals(listOf(Commands.FRAME_ALL), workspace().recentCommands.ids, "kept for the next run")
    }

    @Test
    fun theLatestRunComesFirstAndEachIsListedOnce() {
        val recent = RecentCommands(RunPreferences())
        listOf("a", "b", "a", "c").forEach(recent::ran)
        assertEquals(listOf("c", "a", "b"), recent.ids)
        assertEquals(listOf("c", "a", "b", "d", "e"), recent.first(listOf("a", "b", "d", "c", "e")) { it })
    }

    @Test
    fun aQuickListMadeInTheSettingsOpensThePaletteOnItsCommandsAloneFromItsKeys() = uiTest {
        val workspace = workspace()
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        onNodeWithText("Quicklists").performClick()
        onNodeWithTag(ADD_QUICK_LIST).performClick()
        typedIn(hasTestTag("$QUICK_LIST_NAME:1")).performTextReplacement("Views")
        typedIn(hasTestTag("$QUICK_LIST_ADD:1")).performTextInput("Frame all")
        onNode(hasText("Frame all") and hasAnyAncestor(hasTestTag(QUICK_LIST_FOUND))).performClick()
        typedIn(hasTestTag("$QUICK_LIST_ADD:1")).performTextInput("Show all")
        onNode(hasText("Show all volumes") and hasAnyAncestor(hasTestTag(QUICK_LIST_FOUND))).performClick()
        waitForIdle()
        assertEquals(listOf(QuickList("Views", listOf(Commands.FRAME_ALL, Commands.SHOW_ALL))), workspace.quickLists.lists)
        assertEquals(workspace.quickLists.lists, workspace().quickLists.lists, "kept for the next run")
        workspace.keymap.keymap.copy("Mine")
        workspace.keymap.bind(QuickLists.commandOf(1), "Ctrl+Q")
        workspace.closeSettings()
        workspace.show(workspace.tabs.first { it is Tab.Part })
        waitForIdle()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) } }
        waitForIdle()
        assertEquals(1, workspace.paletteList)
        onNodeWithText("Frame all").assertExists()
        onNodeWithText("Show all volumes").assertDoesNotExist()
        onNodeWithText("Undo").assertDoesNotExist()
        val field = hasSetTextAction() and hasContentDescription(Language.spoken.searchIn("Views"))
        onNode(field).performTextInput("frame")
        onNode(field).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(null, workspace.paletteList, "closed as the command runs")
    }

    @Test
    fun aQuickListsCommandsMoveAndComeOutAndTheListGoes() {
        val lists = QuickLists(RunPreferences())
        val number = checkNotNull(lists.add("Mine"))
        listOf("a", "b", "c", "a").forEach { lists.addTo(number, it) }
        lists.reorder(number, listOf("c", "a", "b"))
        lists.takeFrom(number, "a")
        assertEquals(listOf("c", "b"), lists.at(number)?.commands)
        lists.remove(number)
        assertEquals(emptyList(), lists.lists)
    }
}
