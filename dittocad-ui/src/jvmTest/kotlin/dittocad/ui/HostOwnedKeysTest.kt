package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.isycat.editormodule.Command as HostCommand

/**
 * Keys in the host's window, which runs its own commands before dittoCAD's: Ctrl+Tab and Ctrl+Shift+Tab bring forward
 * the tab used before and the one used longest ago, as dittoCAD's rule has it (report 585), never the next along the bar;
 * a command the host runs itself is listed and bound once, the host's, so rebinding it changes what the keys do.
 */
class HostOwnedKeysTest {
    // As the app binds them: the host's settings for dittoCAD's program.
    private val keys = CadKeys(dittoHostSettings(null, dittoProgram("dittocad", NO_ICON) { error("no workspace") }).keymap)

    @Test
    fun ctrlTabIsTheTabUsedBeforeNotTheHostsNextAlongTheBar() {
        assertEquals(listOf(chordOf("Ctrl+Tab")), keys.chordsFor(TabCommands.NEXT_TAB))
        assertEquals(listOf(chordOf("Ctrl+Shift+Tab")), keys.chordsFor(TabCommands.PREVIOUS_TAB))
        assertEquals(emptyList(), keys.keymap.chords(HostCommand.NEXT_TAB), "the host's next tab takes no keys of dittoCAD's")
        assertEquals(emptyList(), keys.keymap.chords(HostCommand.PREVIOUS_TAB))
    }

    @Test
    fun aCommandTheHostRunsIsBoundOnceTheHosts() {
        val ran = mapOf(
            Commands.NEW_DOCUMENT to HostCommand.NEW,
            Commands.OPEN to HostCommand.OPEN,
            Commands.SAVE to HostCommand.SAVE,
            Commands.SAVE_AS to HostCommand.SAVE_AS,
            Commands.CLOSE_TAB to HostCommand.CLOSE_TAB,
            Commands.SETTINGS to HostCommand.PREFERENCES,
        )
        for ((own, host) in ran) {
            assertNull(keys.declarationOf(own), "$own is not a second key on the keyboard page")
            assertEquals(keys.keymap.chords(host), keys.chordsFor(own), "$own's menu row shows the host's keys")
            assertTrue(keys.chordsFor(own).isNotEmpty(), "$own has keys")
        }
    }
}
