package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf

/**
 * The rows the elements panel shows now, each by what it stands for and where its top is, so the arrow keys step
 * through them as they are drawn, folded elements, sketches and pieces as they stand (report 343).
 */
class ShownRows {
    private val tops = mutableStateMapOf<Selection, Float>()

    /** Where a Shift-click's range starts: the row last clicked without Shift, or stepped to with the arrow keys. */
    var anchor: Selection? = null

    /** [row] is drawn with its top at [top]. */
    fun at(row: Selection, top: Float) {
        tops[row] = top
    }

    /** [row] is no longer drawn. */
    fun gone(row: Selection) {
        tops.remove(row)
    }

    /** The rows drawn from [from] to [to], both ends in, top first; none where either is not shown. */
    fun between(from: Selection, to: Selection): List<Selection> {
        val order = tops.entries.sortedBy { it.value }.map { it.key }
        val (start, end) = listOf(order.indexOf(from), order.indexOf(to)).sorted()
        return if (start < 0) emptyList() else order.subList(start, end + 1)
    }

    /** The row [by] rows below [from], above for less than nothing; null where [from] is not shown or none is there. */
    fun step(from: Selection, by: Int): Selection? {
        val order = tops.entries.sortedBy { it.value }.map { it.key }
        val index = order.indexOf(from).takeIf { it >= 0 } ?: return null
        return order.getOrNull(index + by)
    }
}

/** The row [by] rows down or up from the last picked, as the panel draws them; null where there is none. */
fun Session.rowStep(by: Int): Selection? = view.selection.rows.lastOrNull()?.let { view.shownRows.step(it, by) }

/**
 * Picks every row drawn from the anchor to [row], as a Shift-click does in any file list, the rows already picked kept
 * too where [keeping] (Ctrl with Shift); rows inside folded elements are not drawn, so not in it. Without an anchor still
 * shown, [row] alone is picked and becomes the anchor.
 */
fun Session.pickRowsTo(row: Selection, keeping: Boolean) {
    val pickable = { picked: Selection -> picked is Selection.Element || picked is Selection.Feature }
    val range = view.shownRows.anchor?.let { view.shownRows.between(it, row) }.orEmpty()
    if (range.isEmpty()) view.shownRows.anchor = row
    val picked = range.ifEmpty { listOf(row) }.filter(pickable)
    val kept = if (keeping) view.selection.rows.filter { pickable(it) && it !in picked } else emptyList()
    view.select(rowsOf(kept + picked))
}

/** Picks the row [by] rows down or up from the last picked, which a Shift-click's range then starts from. */
fun Session.stepRow(by: Int) {
    val row = checkNotNull(rowStep(by))
    view.select(row)
    view.shownRows.anchor = row
}
