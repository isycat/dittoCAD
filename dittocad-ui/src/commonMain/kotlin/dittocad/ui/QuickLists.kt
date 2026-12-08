package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A list of commands the user put together under a [name] of their own, opened by one key, as JetBrains' quick lists are. */
data class QuickList(val name: String, val commands: List<String>)

/**
 * The user's quick lists, at most [SLOTS], kept in [preferences] between runs. Each opens as the palette with its own
 * commands alone, in its order, from its own command ([QuickLists.commandOf]), which takes keys as any command does.
 */
class QuickLists(private val preferences: Preferences) {
    /** The lists, in the order they were made: the first is opened by quick list command 1. */
    var lists: List<QuickList> by mutableStateOf(load())
        private set

    /** The list opened by quick list command [number], from 1; null where there is none. */
    fun at(number: Int): QuickList? = lists.getOrNull(number - 1)

    /** Adds an empty list called [name], returning its number; null where there are [SLOTS] already. */
    fun add(name: String): Int? {
        if (lists.size >= SLOTS) return null
        change(lists + QuickList(name, emptyList()))
        return lists.size
    }

    /** Names list [number] [name]. */
    fun rename(number: Int, name: String) = edit(number) { it.copy(name = name) }

    /** Takes list [number] away; the lists after it move up a number. */
    fun remove(number: Int) = change(lists.filterIndexed { index, _ -> index != number - 1 })

    /** Adds [command] to the end of list [number], where it is not in it already. */
    fun addTo(number: Int, command: String) = edit(number) { if (command in it.commands) it else it.copy(commands = it.commands + command) }

    /** Takes [command] out of list [number]. */
    fun takeFrom(number: Int, command: String) = edit(number) { it.copy(commands = it.commands - command) }

    /** Moves [command] in list [number] by [steps], up for fewer, as far as the list's ends. */
    fun move(number: Int, command: String, steps: Int) = edit(number) { list ->
        val from = list.commands.indexOf(command)
        if (from < 0) return@edit list
        val to = (from + steps).coerceIn(0, list.commands.lastIndex)
        list.copy(commands = list.commands.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun edit(number: Int, how: (QuickList) -> QuickList) {
        if (number !in 1..lists.size) return
        change(lists.mapIndexed { index, list -> if (index == number - 1) how(list) else list })
    }

    private fun change(next: List<QuickList>) {
        for (number in 1..SLOTS) {
            val list = next.getOrNull(number - 1)
            preferences[nameKey(number)] = list?.name
            preferences[commandsKey(number)] = list?.commands?.joinToString(SEPARATOR)
        }
        lists = next
    }

    private fun load(): List<QuickList> = (1..SLOTS).mapNotNull { number ->
        val name = preferences[nameKey(number)] ?: return@mapNotNull null
        QuickList(name, preferences[commandsKey(number)]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty())
    }

    companion object {
        /** How many lists there can be, each with a command of its own. */
        const val SLOTS = 9

        private const val SEPARATOR = "\n"

        private fun nameKey(number: Int) = "quick.$number.name"

        private fun commandsKey(number: Int) = "quick.$number.commands"

        /** The command that opens list [number]. */
        fun commandOf(number: Int) = "view.quick-list.$number"

        /** What a list is called until it is named. */
        fun defaultName(number: Int) = "Quicklist $number"

        /** A command for each list: it opens the palette with the list's commands alone, and is called as the list is. */
        val COMMANDS: List<Command> = (1..SLOTS).map { number ->
            val icon = Icons.AutoMirrored.Outlined.PlaylistPlay
            Command(
                commandOf(number),
                defaultName(number),
                Language.spoken.view(),
                icon,
                available = { it.quickLists.at(number) != null },
                looks = { workspace -> workspace.quickLists.at(number)?.let { Look(it.name.ifBlank { defaultName(number) }, icon) } },
            ) { it.openQuickList(number) }
        }
    }
}

/** Opens the palette with quick list [number]'s commands alone. */
fun Workspace.openQuickList(number: Int) {
    if (quickLists.at(number) == null) return
    paletteList = number
    paletteOpen = true
}
