package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals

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
        assertEquals("Apply" to "Apply (Enter)", apply)
        assertEquals("Cancel", cancel.first)
        assertEquals("Cancel (${workspace.keymap.keysFor(Commands.BACK)})", cancel.second)
        workspace.keymap.copy("mine")
        workspace.keymap.bind(MoveCommands.TOOL_APPLY, "Ctrl+Enter")
        assertEquals("Apply" to "Apply (Ctrl+Enter)", toolButtons(OpenTool.Reach, keys).first, "the tooltip follows the user's keys")
    }
}
