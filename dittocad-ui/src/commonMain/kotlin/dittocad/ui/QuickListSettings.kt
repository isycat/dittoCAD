package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.matchScore
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.Keycaps
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.MenuChoices
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.SearchField
import com.isycat.compose.ditto.Field as SharedField

/** The settings' page of quicklists: each to change in place, found by its name or the commands it lists, and one added. */
internal fun SettingRows.quickLists(workspace: Workspace) {
    val lists = workspace.quickLists
    whole(Language.spoken.quicklists()) { Caption(Language.spoken.aQuicklistOpensThePaletteWith(), Modifier.padding(bottom = 12.dp)) }
    lists.lists.forEachIndexed { index, list ->
        val titles = list.commands.mapNotNull { id -> workspace.commandsById[id]?.title }
        whole(list.name, titles) { QuickListEditor(workspace, index + 1, list) }
    }
    whole(Language.spoken.addAQuicklist()) {
        Button(
            Language.spoken.addAQuicklist(),
            { lists.add(QuickLists.defaultName(lists.lists.size + 1)) },
            modifier = Modifier.testTag(ADD_QUICK_LIST),
            icon = Icons.Outlined.Add,
            enabled = lists.lists.size < QuickLists.SLOTS,
        )
    }
}

@Composable
private fun QuickListEditor(workspace: Workspace, number: Int, list: QuickList) {
    val lists = workspace.quickLists
    Column(
        Modifier.padding(
            bottom = 10.dp,
        ).widthIn(max = LIST_WIDTH).fillMaxWidth().background(Ditto.colors.surfaceLow, RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp).testTag("$QUICK_LIST:$number"),
        Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.heightIn(min = 36.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            SharedField(
                list.name,
                { written -> lists.rename(number, written) },
                Language.spoken.name(),
                Modifier.width(NAME_WIDTH).typingField { it.hasFocus }.testTag("$QUICK_LIST_NAME:$number"),
                placeholder = QuickLists.defaultName(number),
                live = true,
            )
            val keys = keysFor(workspace, QuickLists.commandOf(number))
            if (keys.isEmpty()) Caption(Language.spoken.noKeys()) else Keycaps(keys)
            Spacer(Modifier.weight(1f))
            IconButton(Icons.Outlined.Delete, Language.spoken.removeNamed(list.name), { lists.remove(number) })
        }
        EditedCommands(
            workspace,
            list.commands,
            list.name,
            "$QUICK_LIST_ADD:$number",
            order = { lists.reorder(number, it) },
            take = { lists.takeFrom(number, it) },
            add = { lists.addTo(number, it) },
        )
    }
}

/**
 * The [commands] of a list called [name], in order, each dragged to another place ([order]) or taken out by [take], and a
 * search of every other command under them, the one chosen added by [add]; the search's box tagged [adding].
 */
@Composable
internal fun EditedCommands(
    workspace: Workspace,
    commands: List<String>,
    name: String,
    adding: String,
    order: (List<String>) -> Unit,
    take: (String) -> Unit,
    add: (String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val items = commands.mapNotNull { id ->
        workspace.commandsById[id]?.let { command ->
            ListItem(id, command.lookIn(workspace).title, icon = command.icon, field = { Keycaps(keysFor(workspace, id)) })
        }
    }
    ItemList(items, picked = null, onPick = {}, onRemove = take, onMove = { id, to -> order(commands.moved(id, to)) })
    // A command added empties the field, which keeps the keyboard for the next.
    var added by remember { mutableIntStateOf(0) }
    key(added) {
        SearchField(
            typed,
            { typed = it },
            Language.spoken.addACommandTo(name),
            Modifier.fillMaxWidth().padding(top = 4.dp).typingField { it.hasFocus }.testTag(adding),
            focused = added > 0,
        )
    }
    val wanted = typed.trim()
    if (wanted.isNotEmpty()) {
        workspace.commands
            // A quick list is offered where there is one: each can be added as any command can.
            .filter { it.id !in commands && (it !in QuickLists.COMMANDS || it.available(workspace)) }
            .mapNotNull { command -> matchScore(wanted, command.lookIn(workspace).title)?.let { command to it } }
            .sortedByDescending { it.second }
            .take(FOUND)
            .map { (command, _) ->
                MenuItem(command.lookIn(workspace).title, command.icon) {
                    add(command.id)
                    typed = ""
                    added++
                }
            }.let { found ->
                if (found.isNotEmpty()) MenuChoices(found, lit = -1, Modifier.heightIn(max = FOUND_HEIGHT).testTag(QUICK_LIST_FOUND))
            }
    }
}

/** Mark the quick lists' settings: the button that adds one, each list by number, its name, its search and what it finds. */
const val ADD_QUICK_LIST = "add-quick-list"
const val QUICK_LIST = "quick-list"
const val QUICK_LIST_NAME = "quick-list-name"
const val QUICK_LIST_ADD = "quick-list-add"
const val QUICK_LIST_FOUND = "quick-list-found"

internal val LIST_WIDTH = 640.dp
private val NAME_WIDTH = 220.dp
private val FOUND_HEIGHT = 240.dp

// As many commands as a search for one to add shows.
private const val FOUND = 6
