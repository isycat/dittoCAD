package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A tool's Apply and Cancel say their word alone; the keys that do them, as the keymap binds them now, are in their
 * tooltips.
 */
class ToolButtonWordsTest {
    @Test
    fun applyAndCancelHaveNoKeyInTheirLabelAndTheBoundKeysInTheirTooltip() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val keys = { id: String -> workspace.keymap.keysFor(id) }
        val (apply, cancel) = toolButtons(OpenTool.Reach, keys)
        assertEquals("Apply" to "Apply (Enter)", apply.word to apply.tip)
        assertEquals("Cancel", cancel.word)
        assertEquals("Cancel (${workspace.keymap.keysFor(Commands.BACK)})", cancel.tip)
        workspace.keymap.keymap.copy("mine")
        workspace.keymap.bind(MoveCommands.TOOL_APPLY, "Ctrl+Enter")
        assertEquals("Apply (Ctrl+Enter)", toolButtons(OpenTool.Reach, keys).first.tip, "the tooltip follows the user's keys")
    }

    /** Regression case 695: Apply is drawn as every main action is, filled in the accent; Cancel as a plain one. */
    @Test
    fun applyIsTheMainActionAndCancelAPlainOne() {
        listOf(OpenTool.Reach, OpenTool.PickFace, OpenTool.PickCurves).forEach { tool ->
            val (apply, cancel) = toolButtons(tool) { null }
            assertTrue(apply.main, "$tool: Apply is the main action")
            assertFalse(cancel.main, "$tool: Cancel is a plain action")
        }
    }
}
