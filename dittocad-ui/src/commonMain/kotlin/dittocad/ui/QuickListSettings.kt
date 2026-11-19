package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.SearchField
import com.isycat.compose.components.matchScore

/**
 * The user's quick lists, each a name and the commands it lists, in order, as JetBrains keeps them: a list is added,
 * named, filled from a search of every command, its commands moved up and down or taken out, and taken away. Each
 * list's own command takes keys in Keybindings as any command does.
 */
@Composable
internal fun QuickListSettings(workspace: Workspace) = SettingsColumn {
    val lists = workspace.quickLists
    Caption(
        "A quick list opens the palette with its commands alone, in its order. Give it keys in Keybindings, where it is " +
            "listed under its name.",
        Modifier.padding(bottom = 12.dp),
    )
    lists.lists.forEachIndexed { index, list -> QuickListEditor(workspace, index + 1, list) }
    OutlinedButton(
        onClick = { lists.add(QuickLists.defaultName(lists.lists.size + 1)) },
        enabled = lists.lists.size < QuickLists.SLOTS,
        modifier = Modifier.padding(top = 8.dp).testTag(ADD_QUICK_LIST),
    ) { Text("Add a quick list") }
}

/** The quick lists the settings' search finds, by their names or the commands they list, each to change in place. */
@Composable
internal fun QuickListsFound(workspace: Workspace) {
    val query = LocalSettingsQuery.current
    workspace.quickLists.lists.forEachIndexed { index, list ->
        val titles = list.commands.mapNotNull { id -> workspace.commands.firstOrNull { it.id == id }?.title }
        if (finds(query, listOf(list.name, LocalSettingsGroup.current) + titles)) QuickListEditor(workspace, index + 1, list)
    }
}

@Composable
private fun QuickListEditor(workspace: Workspace, number: Int, list: QuickList) {
    val lists = workspace.quickLists
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp).testTag("$QUICK_LIST:$number")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(
                list.name,
                { written -> lists.rename(number, written.filter { it != '\n' && it != '\t' }) },
                Modifier.weight(1f).testTag("$QUICK_LIST_NAME:$number"),
                placeholder = QuickLists.defaultName(number),
            )
            Caption(workspace.keymap.keysFor(QuickLists.commandOf(number)) ?: "No keys", Modifier.padding(horizontal = 12.dp))
            PanelButton(Icons.Outlined.Delete, "Remove ${list.name}") { lists.remove(number) }
        }
        EditedCommands(
            workspace,
            list.commands,
            list.name,
            "$QUICK_LIST_ADD:$number",
            move = { id, steps -> lists.move(number, id, steps) },
            take = { lists.takeFrom(number, it) },
            add = { lists.addTo(number, it) },
        )
    }
}

/**
 * The [commands] of a list called [name], in order, each moved up and down by [move] or taken out by [take], and a
 * search of every other command under them, the one chosen added by [add]; the search's box tagged [adding].
 */
@Composable
internal fun EditedCommands(
    workspace: Workspace,
    commands: List<String>,
    name: String,
    adding: String,
    move: (String, Int) -> Unit,
    take: (String) -> Unit,
    add: (String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    commands.forEach { id ->
        val command = workspace.commands.firstOrNull { it.id == id } ?: return@forEach
        Row(Modifier.fillMaxWidth().height(LISTED_ROW), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(LISTED_ICON_COLUMN)) {
                command.icon?.let { Icon(it, null, Modifier.size(LISTED_ICON), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text(command.lookIn(workspace).title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            PanelButton(Icons.Outlined.ArrowUpward, "Move up", enabled = commands.first() != id) { move(id, -1) }
            PanelButton(Icons.Outlined.ArrowDownward, "Move down", enabled = commands.last() != id) { move(id, 1) }
            PanelButton(Icons.Outlined.Close, "Take out of $name") { take(id) }
        }
    }
    SearchField(
        typed,
        { typed = it },
        Modifier.fillMaxWidth().padding(top = 4.dp).typingField { it.hasFocus }.testTag(adding),
        placeholder = "Add a command to $name",
    )
    val wanted = typed.trim()
    if (wanted.isNotEmpty()) {
        workspace.commands
            // A quick list is offered where there is one: each can be added as any command can.
            .filter { it.id !in commands && (it !in QuickLists.COMMANDS || it.available(workspace)) }
            .mapNotNull { command -> matchScore(wanted, command.lookIn(workspace).title)?.let { command to it } }
            .sortedByDescending { it.second }
            .take(FOUND)
            .forEach { (command, _) ->
                Text(
                    command.lookIn(workspace).title,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().clickable {
                        add(command.id)
                        typed = ""
                    }.padding(start = LISTED_ICON_COLUMN, top = 6.dp, bottom = 6.dp).testTag(QUICK_LIST_FOUND),
                )
            }
    }
}

/** Mark the quick lists' settings: the button that adds one, each list by number, its name, its search and what it finds. */
const val ADD_QUICK_LIST = "add-quick-list"
const val QUICK_LIST = "quick-list"
const val QUICK_LIST_NAME = "quick-list-name"
const val QUICK_LIST_ADD = "quick-list-add"
const val QUICK_LIST_FOUND = "quick-list-found"

private val LISTED_ROW = 36.dp
private val LISTED_ICON = 18.dp
private val LISTED_ICON_COLUMN = 32.dp

// As many commands as a search for one to add shows.
private const val FOUND = 6
