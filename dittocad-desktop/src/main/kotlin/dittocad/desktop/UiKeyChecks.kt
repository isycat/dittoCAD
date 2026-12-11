package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.CadKeys
import dittocad.ui.Commands
import dittocad.ui.KEY_ROW
import dittocad.ui.SETTINGS_SEARCH
import dittocad.ui.closeSettings
import java.awt.event.KeyEvent

internal const val REBIND_KEY_CHECK = "rebind-key"

/**
 * `rebind-key` (milestone M2, the keybinding editor): a new document's box; the settings opened and "add box" searched,
 * Add box's row found clicked to open the host's Keyboard page, "add box" searched there, its keys clicked, J pressed and
 * Enter to keep it, as the page records keys. The change goes to a copy of the shipped scheme of the user's own. Add box
 * takes J, and J pressed on the model adds a box.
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
    if (!settles("the keys page open") { keyboardSearch() != null }) {
        val shown = step("reading the window's texts") { nodes.map(::textOf).filter(String::isNotBlank).distinct().take(SHOWN) }
        fail("$name: a click on $ADD_BOX_TITLE's row opens no keys page; the window shows ${shown.joinToString(" | ")}")
    }
    clickAt(step("the keys page's search") { keyboardSearch()!!.boundsInRoot.center }, "the keys page's search")
    typed(SEARCHED)
    if (!settles("Add box's keys shown") { addBoxKeys() != null }) fail("$name: the keys page shows no keys for $ADD_BOX_TITLE")
    clickAt(step("Add box's keys") { addBoxKeys()!!.boundsInRoot.center }, "$ADD_BOX_TITLE's keys")
    if (!settles("the keys recording") {
            step("reading the page's texts") { nodes.map(::textOf) }.contains(RECORDING)
        }
    ) {
        fail("$name: a click on $ADD_BOX_TITLE's keys does not record keys")
    }
    key(KeyEvent.VK_J, 'j', "J, the new keys")
    key(KeyEvent.VK_ENTER, KeyEvent.VK_ENTER.toChar(), "Enter, keeping J")
    if (!settles("Add box bound to J") { workspace.keymap.keysFor(Commands.ADD_BOX) == "J" }) {
        fail("$name: Add box's keys are ${workspace.keymap.keysFor(Commands.ADD_BOX)} in ${workspace.keymap.keymap.scheme}, not J")
    }
    step("back on the model") { workspace.closeSettings() }
    val volumes = step("counting the volumes") { session.part.features.size }
    key(KeyEvent.VK_J, 'j', "J on the model")
    if (!settles("a box added by J") { session.part.features.size == volumes + 1 }) fail("$name: J on the model added nothing")
    return "Add box rebound to J on the host's keys page, in a copy named ${workspace.keymap.keymap.scheme}; J on the model added a box"
}

/**
 * The Keyboard page's own search, the box saying what it finds while empty: a page of the host's Preferences, in place
 * of dittoCAD's settings page, whose search is gone with it.
 */
private fun UiRun.keyboardSearch() = nodes.firstOrNull { node ->
    SemanticsActions.SetText in node.config &&
        (sequenceOf(node) + generateSequence(node.parent) { it.parent }.take(ROW_DEPTH)).any { near ->
            nodesUnder(near).any { textOf(it) == KEYS_SEARCH_EMPTY }
        }
}

/**
 * Add box's keys on the Keyboard page: tagged by its key where it has some, else the one box saying it has none in the
 * nearest row naming Add box; none where that row holds more than one.
 */
private fun UiRun.addBoxKeys() = nodesTagged("keys ${CadKeys.CONTEXT.id}/${Commands.ADD_BOX} ", prefix = true).firstOrNull()
    ?: nodes.filter(::saysNoKeys).singleOrNull { box ->
        generateSequence(box.parent) { it.parent }.take(ROW_DEPTH)
            .firstOrNull { row -> nodesUnder(row).any { textOf(it) == ADD_BOX_TITLE } }
            ?.let { row -> nodesUnder(row).count(::saysNoKeys) == 1 } == true
    }

/** A keys box to click that says it has no keys. */
private fun saysNoKeys(node: SemanticsNode) = SemanticsActions.OnClick in node.config && nodesUnder(node).any { textOf(it) == NO_KEYS }

private fun nodesUnder(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
    listOf(node) + node.children.flatMap(::nodesUnder)

private fun textOf(node: androidx.compose.ui.semantics.SemanticsNode): String =
    node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

private const val SEARCHED = "add box"
private const val SHOWN = 40

// What the Keyboard page's keys box says for a command with no keys, and how far above it the command's row starts.
private const val NO_KEYS = "None"

// What the Keyboard page's search says while nothing is typed in it.
private const val KEYS_SEARCH_EMPTY = "Find a command, or keys such as Ctrl+D"
private const val ROW_DEPTH = 3
private const val ADD_BOX_TITLE = "Add box"
private const val RECORDING = "Press the keys…"
