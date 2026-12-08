package dittocad.ui

import toolkit.appshell.keys.Keymap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * dittoCAD's keys in the host's keymap (owner report 303): Standard shipped and read only, a change made in a scheme of the
 * user's own, kept in the keymap file for the next run and put back as it started.
 */
class KeymapTest {
    @Test
    fun aChangeToStandardGoesToACopyOfTheUsersAndIsKeptForTheNextRun() {
        val preferences = RunPreferences()
        val keys = CadKeys(preferences)
        assertTrue(keys.keymap.shipped)
        assertEquals("Ctrl+Space", keys.keysFor(Commands.PALETTE))
        keys.bind(Commands.FRAME_ALL, "Ctrl+Space")
        assertFalse(keys.keymap.shipped, "Standard is never changed: the change is made in a copy")
        assertEquals(Commands.FRAME_ALL, keys.commandFor("Ctrl+Space"))
        assertEquals(null, keys.keysFor(Commands.PALETTE), "rebinding a key takes it from the command that had it")

        val next = CadKeys(preferences)
        assertEquals(keys.keymap.scheme, next.keymap.scheme, "the scheme in use is kept for the next run")
        assertEquals("Ctrl+Space", next.keysFor(Commands.FRAME_ALL), "so are its bindings")
        assertEquals(null, next.keysFor(Commands.PALETTE), "and a command it left without keys")
        next.keymap.choose(Keymap.STANDARD)
        assertTrue(Commands.STANDARD.all { next.isDefault(it.id) }, "Standard is as shipped")
        next.keymap.choose(keys.keymap.scheme)
        next.reset(Commands.PALETTE)
        next.reset(Commands.FRAME_ALL)
        assertEquals("Ctrl+Space", next.keysFor(Commands.PALETTE), "putting a binding back puts Standard's")
        assertTrue(Commands.STANDARD.all { CadKeys(preferences).isDefault(it.id) }, "every binding is back to what it was")
    }

    @Test
    fun everyDefaultIsKeysTheKeymapReadsAndWritesBackAsWritten() {
        val keys = CadKeys()
        CadKeys.DEFAULTS.forEach { (command, written) ->
            assertEquals(written, keys.keysFor(command)?.takeIf { HOST_OS != HostOs.MAC } ?: written, "$command's keys")
        }
        assertEquals(Commands.PEEK, keys.commandFor("Ctrl", setOf(KeyScope.MOVE_TOOL)), "a held command's modifier alone")
    }
}
