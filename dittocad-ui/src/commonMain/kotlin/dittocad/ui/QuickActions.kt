package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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

    /** Puts the commands in [order]. */
    fun reorder(order: List<String>) = change(order)

    private fun change(next: List<String>) {
        preferences[KEY] = next.joinToString(SEPARATOR).ifEmpty { null }
        commands = next
    }

    private companion object {
        const val KEY = "quick.actions"
        const val SEPARATOR = "\n"
    }
}

/** The settings' page of quick actions, found by the page's name or by a command among them. */
internal fun SettingRows.quickActions(workspace: Workspace) {
    val titles = workspace.quickActions.commands.mapNotNull { id -> workspace.commandsById[id]?.lookIn(workspace)?.title }
    whole(QUICK_ACTIONS, titles) { QuickActionsContent(workspace) }
}

/** The quick actions to change: each moved, taken out, or added from a search of every command and quick list. */
@Composable
private fun QuickActionsContent(workspace: Workspace) {
    val actions = workspace.quickActions
    Caption(
        Language.spoken.quickActionsStandAtTheTop(),
        Modifier.padding(bottom = 12.dp),
    )
    Column(Modifier.widthIn(max = LIST_WIDTH).fillMaxWidth()) {
        EditedCommands(workspace, actions.commands, QUICK_ACTIONS, QUICK_ACTION_ADD, actions::reorder, actions::take, actions::add)
    }
}

/** What the quick actions are called, and the tag of the search that adds one. */
val QUICK_ACTIONS: String get() = Language.spoken.quickActions()
const val QUICK_ACTION_ADD = "quick-action-add"
