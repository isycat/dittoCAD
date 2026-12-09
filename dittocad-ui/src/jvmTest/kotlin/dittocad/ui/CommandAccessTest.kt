package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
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
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("Frame all")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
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
        onNodeWithTag("$QUICK_LIST_NAME:1").performTextReplacement("Views")
        onNodeWithTag("$QUICK_LIST_ADD:1").performTextInput("Frame all")
        onAllNodesWithTag(QUICK_LIST_FOUND)[0].performClick()
        onNodeWithTag("$QUICK_LIST_ADD:1").performTextInput("Show all")
        onAllNodesWithTag(QUICK_LIST_FOUND)[0].performClick()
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
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("frame")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(null, workspace.paletteList, "closed as the command runs")
    }

    @Test
    fun aQuickListsCommandsMoveAndComeOutAndTheListGoes() {
        val lists = QuickLists(RunPreferences())
        val number = checkNotNull(lists.add("Mine"))
        listOf("a", "b", "c", "a").forEach { lists.addTo(number, it) }
        lists.move(number, "c", -2)
        lists.takeFrom(number, "a")
        assertEquals(listOf("c", "b"), lists.at(number)?.commands)
        lists.remove(number)
        assertEquals(emptyList(), lists.lists)
    }
}
