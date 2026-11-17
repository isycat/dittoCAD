package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The commands last run from the palette, the latest first, kept in [preferences] between runs: the palette lists them
 * next after the selection's actions, so what the user reaches for most is found with nothing typed, and comes first
 * among results that match as well.
 */
class RecentCommands(private val preferences: Preferences) {
    /** The ids of the commands last run, the latest first, at most [KEPT]. */
    var ids: List<String> by mutableStateOf(preferences[KEY]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty().take(KEPT))
        private set

    /** Notes that [command] was run, the latest of them. */
    fun ran(command: String) {
        ids = (listOf(command) + (ids - command)).take(KEPT)
        preferences[KEY] = ids.joinToString(SEPARATOR)
    }

    /** [commands] with those run last first, the latest first, the rest in their own order. */
    fun <T> first(commands: List<T>, id: (T) -> String): List<T> {
        val at = ids.withIndex().associate { (index, command) -> command to index }
        val (recent, rest) = commands.partition { id(it) in at }
        return recent.sortedBy { at.getValue(id(it)) } + rest
    }

    private companion object {
        const val KEY = "palette.recent"
        const val SEPARATOR = "\n"

        /** As many as fill the palette's first page. */
        const val KEPT = 8
    }
}
