package dittocad.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ManageSearch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.SearchField
import dittocad.model.document.Part
import dittocad.model.evaluation.sourceOf

/**
 * The elements panel's search, over its rows: what is typed finds rows by name as it is typed, each listed with the rows
 * it stands in, open; Escape empties it, and empty, gives the keyboard back to the window. It changes nothing of the model
 * nor of what is folded.
 */
@Composable
internal fun ElementsSearch(folds: TreeFolds) {
    val focus = remember { FocusRequester() }
    val home = LocalHome.current
    LaunchedEffect(folds.searchAsked) {
        if (folds.searchAsked) {
            focus.requestFocus()
            folds.searchAsked = false
        }
    }
    SearchField(
        folds.search,
        { folds.search = it },
        Language.spoken.searchElements(),
        Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp).typingField {
            it.hasFocus
        }.focusRequester(focus).testTag(ELEMENTS_SEARCH),
        onEscape = home?.let { { true.also { _ -> it.requestFocus() } } },
    )
}

/** The command that searches the elements. */
object ElementsSearchCommands {
    const val FIND_ELEMENTS = "view.find-elements"

    /** Gives the elements panel's search the keyboard: rows are found by name. */
    val ALL: List<Command> get() = listOf(
        Command(FIND_ELEMENTS, Language.spoken.searchElements(), Language.spoken.view(), Icons.Outlined.ManageSearch, available = {
            it.front !=
                null
        }) { workspace ->
            workspace.panels.show(Panel.ELEMENTS)
            workspace.session.view.folds.searchElements()
        },
    )
}

/** Marks the field the elements are searched in. */
const val ELEMENTS_SEARCH = "elements-search"

/** The rows [query] finds by name, every row open, each with the rows it stands in. */
internal fun Session.rowsFound(query: String): List<ListRow> {
    val every = listRows(Always(), emptyMap(), Always())
    return keptWithParents(every, ListRow::depth) { finds(query, nameOf(it)) }
}

/**
 * [rows], a tree listed top first each [depth] in from the row it stands in, with those [found] kept and every row each
 * stands in: none other.
 */
internal fun <T> keptWithParents(rows: List<T>, depth: (T) -> Int, found: (T) -> Boolean): List<T> {
    val kept = BooleanArray(rows.size)
    rows.forEachIndexed { at, row ->
        if (!found(row)) return@forEachIndexed
        kept[at] = true
        var inside = depth(row)
        for (before in at - 1 downTo 0) {
            if (inside == 0) break
            if (depth(rows[before]) < inside) {
                kept[before] = true
                inside = depth(rows[before])
            }
        }
    }
    return rows.filterIndexed { at, _ -> kept[at] }
}

/** What [row] is called, as its row names it. */
internal fun Session.nameOf(row: ListRow): String = when (row) {
    is ListRow.OfLine -> lineLook(row.sketch, row.item)?.let { "${it.text} ${it.detail}" }.orEmpty()
    is ListRow.Proxied -> nameOf(row.shown)
    is ListRow.InPart -> document.partsById[document.sourceOf(row.part)]?.let { nameIn(it, row.row) }.orEmpty()
    else -> nameIn(part, row)
}

private fun nameIn(part: Part, row: ListRow): String = when (row) {
    is ListRow.OfElement -> row.element.name
    is ListRow.OfVolume -> part.featureOrNull(row.id)?.name.orEmpty()
    is ListRow.OfPart -> row.name
    is ListRow.OfAssembly -> row.name
    is ListRow.OfDrawing -> row.drawing.name
    is ListRow.OfPieces -> row.name
    is ListRow.OfPiece -> row.name
    is ListRow.OfHalf -> row.name
    is ListRow.Proxied -> nameIn(part, row.shown)
    is ListRow.InPart -> nameIn(part, row.row)
    // A line's name is its sketch's to say, open in the part being edited alone.
    is ListRow.OfLine -> ""
}

/** Every key open: as the rows are listed while searched, whatever is folded. */
private class Always<K> : AbstractMap<K, Boolean>() {
    override val entries: Set<Map.Entry<K, Boolean>> get() = emptySet()

    override fun get(key: K): Boolean = true

    override fun containsKey(key: K): Boolean = true
}
