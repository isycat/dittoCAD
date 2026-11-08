package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * A user-visible action with a stable id, its menu ([category]) and its icon. The command palette, the menu, context
 * actions and key bindings all run the same commands, so each action exists once.
 */
class Command(
    val id: String,
    val title: String,
    val category: String,
    val icon: ImageVector? = null,
    val available: (Workspace) -> Boolean = { true },
    val run: (Workspace) -> Unit,
)

/** The commands every view offers; the palette and the menu list them all, those not available now greyed out. */
object Commands {
    const val NEW_PART = "document.new-part"
    const val CLOSE_TAB = "document.close"
    const val UNDO = "edit.undo"
    const val REDO = "edit.redo"
    const val PALETTE = "view.command-palette"
    const val CLEAR_SELECTION = "selection.clear"
    const val FRAME_ALL = "view.frame-all"

    private const val FILE = "File"
    private const val EDIT = "Edit"
    private const val VIEW = "View"
    private const val SELECTION = "Selection"

    val STANDARD: List<Command> = listOf(
        Command(NEW_PART, "New part", FILE, Icons.Outlined.Add) { it.newPart() },
        Command(CLOSE_TAB, "Close tab", FILE, Icons.Outlined.Close) { it.close(it.front) },
        Command(UNDO, "Undo", EDIT, Icons.AutoMirrored.Outlined.Undo, available = { it.front.canUndo }) { it.front.undo() },
        Command(REDO, "Redo", EDIT, Icons.AutoMirrored.Outlined.Redo, available = { it.front.canRedo }) { it.front.redo() },
        Command(FRAME_ALL, "Frame all", VIEW, Icons.Outlined.FitScreen) { it.front.frameAll() },
        Command(CLEAR_SELECTION, "Clear selection", SELECTION, Icons.Outlined.Deselect, available = { it.front.selection.isNotEmpty() }) {
            it.front.select(null)
        },
        Command(PALETTE, "Command palette", VIEW, Icons.Outlined.Search) { it.paletteOpen = !it.paletteOpen },
    )

    /** The menu's groups, in order, a divider between each. */
    val MENU: List<List<String>> = listOf(
        listOf(NEW_PART, CLOSE_TAB),
        listOf(UNDO, REDO),
        listOf(FRAME_ALL, CLEAR_SELECTION, PALETTE),
    )
}

/** Key bindings by command id; every binding can be changed, none is hard-wired into a view. */
class Keymap(private val bindings: MutableMap<String, String> = DEFAULTS.toMutableMap()) {
    fun keysFor(command: String): String? = bindings[command]

    fun bind(command: String, keys: String) {
        bindings.entries.removeAll { it.value == keys }
        bindings[command] = keys
    }

    fun commandFor(keys: String): String? = bindings.entries.firstOrNull { it.value == keys }?.key

    companion object {
        val DEFAULTS = mapOf(
            Commands.NEW_PART to "Ctrl+T",
            Commands.CLOSE_TAB to "Ctrl+W",
            Commands.UNDO to "Ctrl+Z",
            Commands.REDO to "Ctrl+Y",
            Commands.PALETTE to "Ctrl+Space",
            Commands.FRAME_ALL to "F",
            Commands.CLEAR_SELECTION to "Escape",
        )
    }
}

/**
 * Ranks [titles] for a typed [query] by subsequence match: every typed character must appear in order; runs of
 * consecutive matches and matches at word starts rank higher. Titles that do not match are left out.
 */
fun rank(query: String, titles: List<String>): List<String> {
    if (query.isBlank()) return titles
    val wanted = query.lowercase().filterNot(Char::isWhitespace)
    return titles.mapNotNull { title -> score(wanted, title)?.let { title to it } }.sortedByDescending { it.second }.map { it.first }
}

/** The score of [query] against [title], or null when [query] is not a subsequence of it. */
private fun score(query: String, title: String): Int? {
    val text = title.lowercase()
    val positions = query.runningFold(-1) { previous, character ->
        if (previous == MISSING) MISSING else text.indexOf(character, previous + 1).takeIf { it >= 0 } ?: MISSING
    }.drop(1)
    if (MISSING in positions) return null
    return positions.withIndex().sumOf { (index, at) ->
        val consecutive = index > 0 && at == positions[index - 1] + 1
        val wordStart = at == 0 || text[at - 1] == ' '
        MATCH + (if (consecutive) CONSECUTIVE else 0) + (if (wordStart) WORD_START else 0)
    }
}

private const val MISSING = -2
private const val MATCH = 1
private const val CONSECUTIVE = 4
private const val WORD_START = 3
