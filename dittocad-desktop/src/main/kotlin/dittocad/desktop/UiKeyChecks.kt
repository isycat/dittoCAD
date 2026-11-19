package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.Commands
import dittocad.ui.KEY_RECORDER
import dittocad.ui.KEY_ROW
import dittocad.ui.KEY_SCHEME_NAME
import dittocad.ui.SETTINGS_SEARCH
import dittocad.ui.Tab
import java.awt.event.KeyEvent

internal const val REBIND_KEY_CHECK = "rebind-key"

/**
 * `rebind-key` (milestone M2, the keybinding editor): a new document's box; the settings opened and "add box" searched,
 * Add box's keys clicked and J pressed. The shipped scheme asks a name for the copy the change is made in, given and
 * Enter. Add box takes J, and J pressed on the model adds a box.
 */
internal fun UiRun.rebindKey(): String {
    val (session, _) = boxDocument()
    step("opening the settings") { workspace.openSettings() }
    if (!settles("the settings' search taking the keyboard") {
            focused(SETTINGS_SEARCH)
        }
    ) {
        fail("$name: the settings' search has no keyboard")
    }
    typed(SEARCHED)
    fun row() = nodesTagged(KEY_ROW).filter { it.config.getOrNull(SemanticsProperties.TestTag) == KEY_ROW }
        .firstOrNull { row -> nodesUnder(row).any { textOf(it) == ADD_BOX_TITLE } }
    if (!settles("Add box's keys listed") { row() != null }) fail("$name: \"$SEARCHED\" searched in the settings lists no $ADD_BOX_TITLE")
    val chip = step("Add box's keys") {
        nodesUnder(row()!!).lastOrNull { SemanticsActions.OnClick in it.config && it.config.getOrNull(SemanticsProperties.Role) == null }
            ?.boundsInRoot
    } ?: fail("$name: $ADD_BOX_TITLE's keys cannot be clicked")
    clickAt(chip.center, "$ADD_BOX_TITLE's keys")
    if (!settles("the keys recording") { focused(KEY_RECORDER) }) fail("$name: a click on $ADD_BOX_TITLE's keys does not record keys")
    key(KeyEvent.VK_J, 'j', "J, the new keys")
    if (settles("a name asked for the copy") { focused(KEY_SCHEME_NAME) }) {
        typed(SCHEME)
        key(KeyEvent.VK_ENTER, '\n', "Enter, the copy named")
    }
    if (!settles("Add box bound to J") { workspace.keymap.keysFor(Commands.ADD_BOX) == "J" }) {
        fail("$name: Add box's keys are ${workspace.keymap.keysFor(Commands.ADD_BOX)} in ${workspace.keymap.scheme.name}, not J")
    }
    step("back on the model") { workspace.close(Tab.Settings) }
    val volumes = step("counting the volumes") { session.part.features.size }
    key(KeyEvent.VK_J, 'j', "J on the model")
    if (!settles("a box added by J") { session.part.features.size == volumes + 1 }) fail("$name: J on the model added nothing")
    return "Add box rebound to J in the settings, in a copy named ${workspace.keymap.scheme.name}; J on the model added a box"
}

private fun nodesUnder(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
    listOf(node) + node.children.flatMap(::nodesUnder)

private fun textOf(node: androidx.compose.ui.semantics.SemanticsNode): String =
    node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

private const val SEARCHED = "add box"
private const val ADD_BOX_TITLE = "Add box"
private const val SCHEME = "Checked"
