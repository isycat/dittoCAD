package dittocad.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The user's quick actions, kept in [preferences] between runs: commands, quick lists among them, listed in their order
 * at the top of the command palette while nothing is typed in it, the first ten numbered 1 to 9 and 0, a number pressed
 * there running its action, as JetBrains' Actions popup does.
 */
class QuickActions(private val preferences: Preferences) {
    /** The commands, in order. */
    var commands: List<String> by mutableStateOf(preferences[KEY]?.split(SEPARATOR)?.filter { it.isNotEmpty() }.orEmpty())
        private set

    /** Adds [command] at the end, where it is not one already. */
    fun add(command: String) {
        if (command !in commands) change(commands + command)
    }

    /** Takes [command] out. */
    fun take(command: String) = change(commands - command)

    /** Moves [command] by [steps], up for fewer, as far as the list's ends. */
    fun move(command: String, steps: Int) {
        val from = commands.indexOf(command)
        if (from < 0) return
        val to = (from + steps).coerceIn(0, commands.lastIndex)
        change(commands.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun change(next: List<String>) {
        preferences[KEY] = next.joinToString(SEPARATOR).ifEmpty { null }
        commands = next
    }

    private companion object {
        const val KEY = "quick.actions"
        const val SEPARATOR = "\n"
    }
}

/** The settings' page of quick actions: each moved, taken out, or added from a search of every command and quick list. */
@Composable
internal fun QuickActionSettings(workspace: Workspace) = SettingsColumn { QuickActionsContent(workspace) }

/** The quick actions to change, in whatever column holds them: their page, or the settings found by a search. */
@Composable
internal fun QuickActionsContent(workspace: Workspace) {
    val actions = workspace.quickActions
    Caption(
        "Quick actions stand at the top of the command palette while nothing is typed in it, the first ten numbered: " +
            "a number pressed there runs its action. A quick list can be one.",
        Modifier.padding(bottom = 12.dp),
    )
    EditedCommands(workspace, actions.commands, QUICK_ACTIONS, QUICK_ACTION_ADD, actions::move, actions::take, actions::add)
}

/** What the quick actions are called, and the tag of the search that adds one. */
const val QUICK_ACTIONS = "Quick actions"
const val QUICK_ACTION_ADD = "quick-action-add"
