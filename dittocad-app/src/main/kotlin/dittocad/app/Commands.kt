package dittocad.app

/**
 * A user-visible action with a stable id. The command box, menus, context actions and key bindings all run the same
 * commands, so each action exists once.
 */
class Command(val id: String, val title: String, val available: (Session) -> Boolean = { true }, val run: (Session) -> Unit)

/** The commands every view offers; the command box lists those available for the session as it is. */
object Commands {
    const val COMMAND_BOX = "view.command-box"
    const val CLEAR_SELECTION = "selection.clear"
    const val FRAME_ALL = "view.frame-all"

    val STANDARD: List<Command> = listOf(
        Command(COMMAND_BOX, "Command box") { it.commandBoxOpen = !it.commandBoxOpen },
        Command(CLEAR_SELECTION, "Clear selection", available = { it.selection.isNotEmpty() }) { it.select(null) },
        Command(FRAME_ALL, "Frame all") { it.frameAll() },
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
            Commands.COMMAND_BOX to "Ctrl+Space",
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
