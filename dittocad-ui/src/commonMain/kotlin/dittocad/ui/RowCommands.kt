package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore

/**
 * What moves the row picked in the elements panel a place up its level or down, as carrying it there does: where a row
 * stands is where it applies, wherever what it builds on leaves a choice. Run by its keys and from the palette, never
 * offered beside the selection (owner, 2026-11-18). Beside them, what goes into a row and out of it, as the arrow keys do in
 * any tree.
 */
object RowCommands {
    const val MOVE_UP = "element.up"
    const val MOVE_DOWN = "element.down"
    const val ROW_IN = "selection.row-in"
    const val ROW_OUT = "selection.row-out"

    private val ELEMENT: String get() = Language.spoken.element()

    /** Whether a part is in front with no sketch open in it, and its picked row has a row [up] its level, or down, to pass. */
    private fun Workspace.steps(up: Boolean) = front?.let { it.view.sketch.feature == null && it.canStep(up) } == true

    /** Whether the row picked last opens or folds, or there is one in it or round it, while nothing is typed. */
    private fun Workspace.crosses(into: Boolean) = !typing && hasPart { it.crossRow(into, apply = false) }

    val ALL: List<Command> get() = listOf(
        Command(
            MOVE_UP,
            Language.spoken.moveUp(),
            ELEMENT,
            Icons.Outlined.ArrowUpward,
            available = { it.steps(up = true) },
        ) { it.front?.step(up = true) },
        Command(
            MOVE_DOWN,
            Language.spoken.moveDown(),
            ELEMENT,
            Icons.Outlined.ArrowDownward,
            available = { it.steps(up = false) },
        ) { it.front?.step(up = false) },
        Command(ROW_IN, Language.spoken.openTheRow(), Commands.EDIT, Icons.Outlined.UnfoldMore, available = { it.crosses(into = true) }) {
            it.session.crossRow(into = true)
        },
        Command(ROW_OUT, Language.spoken.foldTheRow(), Commands.EDIT, Icons.Outlined.UnfoldLess, available = { it.crosses(into = false) }) {
            it.session.crossRow(into = false)
        },
    )
}

/**
 * Goes across from the row picked last: [into] it opens it, or steps to the first row in it where it is open; out of it
 * folds it, or steps to the row holding it. Where not [apply]ing, only says whether it would do anything.
 */
internal fun Session.crossRow(into: Boolean, apply: Boolean = true): Boolean {
    val picked = view.selection.rows.lastOrNull()
    val rows = if (picked == null) emptyList() else view.folds.let { listRows(it.opened, it.folded, it.openedIn) }
    val index = rows.indexOfFirst { it.stands == picked }
    val row = rows.getOrNull(index) ?: return false
    val turns = row.fold == !into
    val next = if (into) {
        rows.getOrNull(index + 1)?.takeIf {
            it.depth > row.depth
        }
    } else {
        rows.take(index).lastOrNull { it.depth < row.depth }
    }
    if (apply && turns) toggleFold(row)
    if (apply && !turns) {
        next?.stands?.let {
            view.select(it)
            view.shownRows.anchor = it
        }
    }
    return turns || next?.stands != null
}
