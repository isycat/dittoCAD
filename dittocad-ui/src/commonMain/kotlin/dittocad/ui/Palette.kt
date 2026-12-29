package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.QuickSearch
import com.isycat.compose.ditto.SearchItem
import dittocad.model.document.ElementId
import dittocad.numbers.withoutFloatNoise

/**
 * The commands that can run where the window is now, and only those (owner, 2026-11-18): the selection's actions first,
 * then those run from it last, each with its menu, icon and keys.
 */
@Composable
internal fun Palette(workspace: Workspace) {
    val list = workspace.paletteList?.let(workspace.quickLists::at)
    val listed = list?.commands?.mapNotNull { id -> workspace.commandsById[id]?.takeIf { it.available(workspace) } }
        ?: paletteCommands(workspace)
    val faint = Ditto.colors.outline
    val item = { command: Command ->
        val look = command.lookIn(workspace)
        val runs = command.available(workspace)
        SearchItem(
            command.listed(look.title),
            Language.spoken.command(),
            look.icon,
            keysReaching(workspace, command.id).orEmpty(),
            command.keywords,
            command.id,
            // One that cannot run here says so, keeping its number.
            if (runs) command.category else Language.spoken.cannotRunHere(),
            iconColor = if (runs) Color.Unspecified else faint,
        ) {
            if (runs) workspace.recentCommands.ran(command.id)
            workspace.runCommand(command.id)
        }
    }
    val items = listed.map(item)
    // The quick actions stand first while nothing is typed, numbered; one that cannot run here stands greyed, keeping its number.
    val quick = if (list == null) {
        workspace.quickActions.commands.mapNotNull { id -> workspace.commandsById[id] }.map(item)
    } else {
        emptyList()
    }
    val found = if (list == null) workspace.front?.let(::partItems).orEmpty() + hostItems(workspace, items) else emptyList()
    val close = {
        workspace.paletteOpen = false
        workspace.paletteList = null
    }
    ClosesOnEscape(close)
    val numbered = quick.mapTo(HashSet()) { it.key }
    QuickSearch(
        items.filter { it.key !in numbered } + found,
        close,
        quick = quick,
        placeholder = list?.let { Language.spoken.searchIn(it.name) } ?: Language.spoken.searchCommandsElementsAndParameters(),
    )
}

/**
 * What the host's quick search finds that the palette's own [listed] do not, by their titles: its files opened lately,
 * its menu's own commands, its modules'; only what can run now, as the palette lists and the host's own search does (its
 * Save, with no document in front, is not listed).
 */
private fun hostItems(workspace: Workspace, listed: List<SearchItem>): List<SearchItem> {
    val titles = listed.mapTo(HashSet()) { it.name.removeSuffix("…") }
    return workspace.hostFound?.invoke().orEmpty().filter { it.enabled && it.title !in titles }.map { result ->
        SearchItem(
            result.title,
            result.what,
            result.icon,
            result.shortcut.orEmpty(),
            key = "${result.what}:${result.detail}:${result.title}",
            detail = result.detail,
            verb = result.verb,
            run = result.run,
        )
    }
}

/**
 * What of [session]'s part the palette finds by name: its elements and features, which it selects, leaving an element
 * open in place when what is chosen is outside it, and its parameters, which it shows in the part's inspector.
 */
private fun partItems(session: Session): List<SearchItem> {
    val part = session.part
    val view = session.view
    fun reach(element: ElementId?) {
        val open = view.editing
        if (open != null && (element == null || element !in part.within(open))) view.enter(null)
    }
    val elements = part.elements.map { element ->
        SearchItem(
            element.name,
            kind = Language.spoken.element(),
            icon = Icons.Outlined.Category,
            key = "element:${element.id}",
            verb = Language.spoken.searchSelects(),
        ) {
            reach(element.id)
            view.select(Selection.Element(element.id))
        }
    }
    val features = part.features.map { feature ->
        val inside = feature.element?.let { " in ${part.element(it).name}" }.orEmpty()
        SearchItem(
            feature.name,
            detail = kindOf(feature) + inside,
            kind = Language.spoken.feature(),
            icon = iconOf(feature),
            key = "feature:${feature.id}",
            verb = Language.spoken.searchSelects(),
        ) {
            reach(feature.element)
            view.select(Selection.Feature(feature.id))
        }
    }
    val values = session.evaluation.parameters.inScope
    val parameters = part.parameters.map { parameter ->
        val value = values[parameter.name]?.let { " = ${it.written(Units.shown)}" }.orEmpty()
        SearchItem(
            parameter.name,
            detail = withoutFloatNoise(parameter.expression) + value,
            kind = Language.spoken.parameter(),
            icon = Icons.Outlined.Tune,
            key = "parameter:${parameter.name}",
            verb = Language.spoken.searchShows(),
        ) {
            view.enter(null)
        }
    }
    return elements + features + parameters
}
