package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf

/**
 * The rows the elements panel shows now, each by what it stands for and where its top is, so the arrow keys step
 * through them as they are drawn, folded elements, sketches and pieces as they stand (report 343).
 */
class ShownRows {
    private val tops = mutableStateMapOf<Selection, Float>()

    /** [row] is drawn with its top at [top]. */
    fun at(row: Selection, top: Float) {
        tops[row] = top
    }

    /** [row] is no longer drawn. */
    fun gone(row: Selection) {
        tops.remove(row)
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
