package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.CadKeys
import dittocad.ui.Commands
import dittocad.ui.KEY_ROW
import dittocad.ui.SETTINGS_PAGE
import dittocad.ui.SETTINGS_SEARCH
import dittocad.ui.closeSettings
import java.awt.event.KeyEvent

internal const val REBIND_KEY_CHECK = "rebind-key"

/**
 * `rebind-key` (milestone M2, the keybinding editor): a new document's box; the settings opened and "add box" searched,
 * Add box's row found clicked to open the host's keys page, "add box" searched there, its keys clicked and J pressed. The
 * change goes to a copy of the shipped scheme of the user's own. Add box takes J, and J pressed on the model adds a box.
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
    fun row() = nodesTagged(KEY_ROW, prefix = true).firstOrNull { row -> nodesUnder(row).any { textOf(it) == ADD_BOX_TITLE } }
    if (!settles("Add box's keys listed") { row() != null }) fail("$name: \"$SEARCHED\" searched in the settings lists no $ADD_BOX_TITLE")
    clickAt(step("Add box's row") { row()!!.boundsInRoot.center }, "$ADD_BOX_TITLE's row")
    // The keys page's own search, the one box there to type in.
    fun search() = nodesTagged(SETTINGS_PAGE).firstOrNull { node ->
        SemanticsActions.SetText in node.config && node.config.getOrNull(SemanticsProperties.TestTag) != SETTINGS_SEARCH
    }
    if (!settles("the keys page open") { search() != null }) fail("$name: a click on $ADD_BOX_TITLE's row opens no keys page")
    clickAt(step("the keys page's search") { search()!!.boundsInRoot.center }, "the keys page's search")
    typed(SEARCHED)
    val keys = "keys ${CadKeys.CONTEXT.id}/${Commands.ADD_BOX} "
    if (!settles("Add box's keys shown") {
            nodesTagged(keys, prefix = true).isNotEmpty()
        }
    ) {
        fail("$name: the keys page shows no keys for $ADD_BOX_TITLE")
    }
    clickAt(step("Add box's keys") { nodesTagged(keys, prefix = true).first().boundsInRoot.center }, "$ADD_BOX_TITLE's keys")
    if (!settles("the keys recording") {
            textsTagged(SETTINGS_PAGE).contains(RECORDING)
        }
    ) {
        fail("$name: a click on $ADD_BOX_TITLE's keys does not record keys")
    }
    key(KeyEvent.VK_J, 'j', "J, the new keys")
    if (!settles("Add box bound to J") { workspace.keymap.keysFor(Commands.ADD_BOX) == "J" }) {
        fail("$name: Add box's keys are ${workspace.keymap.keysFor(Commands.ADD_BOX)} in ${workspace.keymap.keymap.scheme}, not J")
    }
    step("back on the model") { workspace.closeSettings() }
    val volumes = step("counting the volumes") { session.part.features.size }
    key(KeyEvent.VK_J, 'j', "J on the model")
    if (!settles("a box added by J") { session.part.features.size == volumes + 1 }) fail("$name: J on the model added nothing")
    return "Add box rebound to J on the host's keys page, in a copy named ${workspace.keymap.keymap.scheme}; J on the model added a box"
}

private fun UiRun.textsTagged(tag: String): List<String> = step("reading the page's texts") { nodesTagged(tag).map(::textOf) }

private fun nodesUnder(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
    listOf(node) + node.children.flatMap(::nodesUnder)

private fun textOf(node: androidx.compose.ui.semantics.SemanticsNode): String =
    node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

private const val SEARCHED = "add box"
private const val ADD_BOX_TITLE = "Add box"
private const val RECORDING = "Press the keys…"
