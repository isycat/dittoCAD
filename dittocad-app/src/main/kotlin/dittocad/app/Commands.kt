package dittocad.app

/**
 * A user-visible action with a stable id. The command box, menus, context actions and key bindings all run the same
 * commands, so each action exists once.
 */
class Command(
    val id: String,
    val title: String,
    val available: (Session) -> Boolean = { true },
    val run: (Session) -> Unit,
)

/** The commands every view offers; the command box lists those available for the session as it is. */
val STANDARD_COMMANDS: List<Command> = listOf(
    Command("view.command-box", "Command box") { it.commandBoxOpen = !it.commandBoxOpen },
    Command("selection.clear", "Clear selection", available = { it.selection.isNotEmpty() }) { it.select(null) },
    Command("view.frame-all", "Frame all") { it.frameAll() },
)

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
            "view.command-box" to "Ctrl+Space",
            "view.frame-all" to "F",
            "selection.clear" to "Escape",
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
    return titles.mapNotNull { title ->
        score(wanted, title)?.let { title to it }
    }.sortedByDescending { it.second }.map { it.first }
}

private fun score(query: String, title: String): Int? {
    val text = title.lowercase()
    var at = 0
    var total = 0
    var previous = -2
    for (character in query) {
        val found = text.indexOf(character, at)
        if (found < 0) return null
        total +=
            MATCH +
            (if (found == previous + 1) CONSECUTIVE else 0) +
            (if (found == 0 || text[found - 1] == ' ') WORD_START else 0)
        previous = found
        at = found + 1
    }
    return total
}

private const val MATCH = 1
private const val CONSECUTIVE = 4
private const val WORD_START = 3
