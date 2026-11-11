package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Key schemes (owner report 303): Standard shipped and read only, the user's own saved by name, renamed and removed. */
class KeymapTest {
    @Test
    fun standardIsKeptAsItIsAndAChangeGoesToANamedCopy() {
        val preferences = RunPreferences()
        val keymap = Keymap(preferences)
        assertEquals(KeyScheme(Keymap.STANDARD, shipped = true), keymap.scheme)
        assertFailsWith<IllegalStateException>("Standard is never changed") { keymap.bind(Commands.FRAME_ALL, "Ctrl+Space") }
        assertEquals("A name is needed", keymap.nameProblem(" "))
        assertEquals("Standard is taken", keymap.nameProblem("standard"), "a shipped scheme's name is taken")
        keymap.copy("Mine")
        assertEquals(KeyScheme("Mine", shipped = false), keymap.scheme, "the copy is chosen")
        keymap.bind(Commands.FRAME_ALL, "Ctrl+Space")
        assertEquals(Commands.FRAME_ALL, keymap.commandFor("Ctrl+Space"))
        assertEquals(null, keymap.keysFor(Commands.PALETTE), "rebinding a key takes it from the command that had it")

        val next = Keymap(preferences)
        assertEquals("Mine", next.scheme.name, "the scheme chosen is kept for the next run")
        assertEquals("Ctrl+Space", next.keysFor(Commands.FRAME_ALL), "so are its bindings")
        assertEquals(null, next.keysFor(Commands.PALETTE), "and a command it left without keys")
        next.choose(Keymap.STANDARD)
        assertTrue(Commands.STANDARD.all { next.isDefault(it.id) }, "Standard is as shipped")
        next.choose("Mine")
        next.reset(Commands.PALETTE)
        assertEquals("Ctrl+Space", next.keysFor(Commands.PALETTE), "putting a binding back puts Standard's")
        assertEquals(null, next.keysFor(Commands.FRAME_ALL), "taking it from the command that had it since")
        next.reset(Commands.FRAME_ALL)
        assertTrue(Commands.STANDARD.all { Keymap(preferences).isDefault(it.id) }, "every binding is back to what it was")
        assertTrue(listOf(Commands.FRAME_ALL, Commands.PALETTE).all { preferences["keys.1.$it"] == null }, "and nothing is kept for them")
    }

    @Test
    fun theUsersSchemesAreRenamedRemovedAndPutBack() {
        val preferences = RunPreferences()
        val keymap = Keymap(preferences)
        keymap.copy("Mine")
        keymap.unbind(Commands.SAVE)
        keymap.copy("Other")
        assertEquals(null, keymap.keysFor(Commands.SAVE), "a copy has the keys of the scheme it copies")
        assertEquals(listOf(Keymap.STANDARD, "Mine", "Other"), keymap.schemes.map { it.name })
        assertEquals("Mine is taken", keymap.nameProblem("mine"))
        assertEquals(null, keymap.nameProblem("Other", renaming = "Other"), "a scheme may keep its own name")
        keymap.rename("Other", "Laptop")
        assertEquals("Laptop", keymap.scheme.name)
        assertEquals("Laptop", Keymap(preferences).scheme.name, "the new name is kept")

        val removed = assertNotNull(keymap.remove("Laptop"))
        assertEquals(Keymap.STANDARD, keymap.scheme.name, "removing the scheme chosen chooses Standard")
        assertEquals(listOf(Keymap.STANDARD, "Mine"), Keymap(preferences).schemes.map { it.name })
        assertNull(keymap.remove(Keymap.STANDARD), "a shipped scheme is never removed")
        keymap.restore(removed)
        assertEquals("Laptop", keymap.scheme.name, "a removed scheme comes back as it was, chosen")
        assertEquals(null, keymap.keysFor(Commands.SAVE))
        assertEquals(null, Keymap(preferences).keysFor(Commands.SAVE), "and is kept")
    }

    @Test
    fun keysChangedBeforeThereWereSchemesAreTheUsersOwnScheme() {
        val preferences = RunPreferences()
        preferences["keys.${Commands.FRAME_ALL}"] = "G"
        preferences["keys.${Commands.SAVE}"] = ""
        val keymap = Keymap(preferences)
        assertEquals(KeyScheme(Keymap.CARRIED, shipped = false), keymap.scheme)
        assertEquals("G", keymap.keysFor(Commands.FRAME_ALL))
        assertEquals(null, keymap.keysFor(Commands.SAVE))
        assertEquals(null, preferences["keys.${Commands.FRAME_ALL}"], "they are kept in the scheme alone")
        assertEquals("G", Keymap(preferences).keysFor(Commands.FRAME_ALL))
    }
}
