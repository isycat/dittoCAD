package dittocad.ui

import toolkit.appshell.keys.Keymap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * dittoCAD's keys in the host's keymap (regression case 303): Standard shipped and read only, a change made in a scheme of the
 * user's own, kept in the keymap file for the next run and put back as it started.
 */
class KeymapTest {
    @Test
    fun aChangeToStandardGoesToACopyOfTheUsersAndIsKeptForTheNextRun() {
        val preferences = RunPreferences()
        val keys = CadKeys(preferences)
        assertTrue(keys.keymap.shipped)
        assertEquals("Shift+H", keys.keysFor(Commands.SHOW_ALL))
        keys.bind(Commands.FRAME_ALL, "Shift+H")
        assertFalse(keys.keymap.shipped, "Standard is never changed: the change is made in a copy")
        assertEquals(Commands.FRAME_ALL, keys.commandFor("Shift+H"))
        assertEquals(null, keys.keysFor(Commands.SHOW_ALL), "rebinding a key takes it from the command that had it")

        val next = CadKeys(preferences)
        assertEquals(keys.keymap.scheme, next.keymap.scheme, "the scheme in use is kept for the next run")
        assertEquals("Shift+H", next.keysFor(Commands.FRAME_ALL), "so are its bindings")
        assertEquals(null, next.keysFor(Commands.SHOW_ALL), "and a command it left without keys")
        next.keymap.choose(Keymap.STANDARD)
        assertTrue(Commands.STANDARD.all { next.isDefault(it.id) }, "Standard is as shipped")
        next.keymap.choose(keys.keymap.scheme)
        next.reset(Commands.SHOW_ALL)
        next.reset(Commands.FRAME_ALL)
        assertEquals("Shift+H", next.keysFor(Commands.SHOW_ALL), "putting a binding back puts Standard's")
        assertTrue(Commands.STANDARD.all { CadKeys(preferences).isDefault(it.id) }, "every binding is back to what it was")
    }

    @Test
    fun everyDefaultIsKeysTheKeymapReadsAndWritesBackAsWritten() {
        val keys = CadKeys()
        CadKeys.DEFAULTS.forEach { (command, written) ->
            assertEquals(written, keys.chordsFor(command).joinToString(KEYS_OR, transform = ::keysWritten), "$command's keys")
        }
        assertEquals(Commands.PEEK, keys.commandFor("Ctrl", setOf(KeyScope.MOVE_TOOL)), "a held command's modifier alone")
    }
}
