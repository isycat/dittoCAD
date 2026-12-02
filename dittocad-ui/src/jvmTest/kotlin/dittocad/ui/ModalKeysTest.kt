package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * While a dialog or the file picker is open, every key and the mouse's back and forward buttons are its own (owner,
 * 2026-12-02): the keymap behind it runs nothing, whatever path a key takes, and a menu opened over it takes its keys.
 */
class ModalKeysTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)

    @Test
    fun theKeymapRunsNothingBehindAModal() {
        sample.setParameter("hole", "6 mm")
        val taken = mutableListOf<String>()
        val close = {}
        workspace.popups.open(close, { keys -> keys == "Alt+Left" && taken.add(keys) }, modal = true)
        assertTrue(workspace.popups.modal)
        assertFalse(workspace.runKeys("Ctrl+Z"), "Ctrl+Z is not the dialog's")
        assertEquals("6 mm", sample.document.parts.single().parameters.first { it.name == "hole" }.expression, "nothing was undone")
        assertTrue(workspace.runKeys("Alt+Left"), "the dialog takes its own keys")
        assertEquals(listOf("Alt+Left"), taken)
        workspace.popups.gone(close)
        assertFalse(workspace.popups.modal)
        assertTrue(workspace.runKeys("Ctrl+Z"), "closed, the keymap runs again")
    }

    @Test
    fun aMenuOverAModalTakesItsKeysAndEscapeClosesItFirst() {
        val closed = mutableListOf<String>()
        val dialog = { closed += "dialog" }
        val menu = { closed += "menu" }
        workspace.popups.open(dialog, { true }, modal = true)
        workspace.popups.open(menu, { keys -> keys == "R" })
        assertTrue(workspace.runKeys("R"), "the menu over the dialog takes its letter")
        assertFalse(workspace.runKeys("Q"), "a key the menu does not take runs nothing behind")
        assertTrue(workspace.popups.closeNewest())
        assertEquals(listOf("menu"), closed)
    }

    @Test
    fun theMousesBackAndForwardButtonsStepTheModalNotTheWindow() {
        val stepped = mutableListOf<Boolean>()
        workspace.popups.open({}, null, modal = true, steps = { back -> stepped += back })
        assertTrue(workspace.popups.step(back = true))
        assertTrue(workspace.popups.step(back = false))
        assertEquals(listOf(true, false), stepped)
    }

    @Test
    fun aPopupThatIsNoDialogLeavesTheKeymapBe() {
        workspace.popups.open({}, { false })
        assertFalse(workspace.popups.modal)
        assertFalse(workspace.popups.step(back = true), "a menu takes no back button")
    }
}
