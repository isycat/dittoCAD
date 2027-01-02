package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The rows the elements panel lists now, each by what it stands for, top first, in view or scrolled out of it, so the
 * arrow keys step through them as they are listed, folded elements, sketches and pieces as they stand (report 343).
 */
class ShownRows {
    internal var order by mutableStateOf(RowOrder(emptyList()))
    var anchor: Selection? = null
    internal var lineAnchor: ListRow.OfLine? = null
}

/** Positions among selectable rows, rebuilt with the listing, not on each key or selection change. */
internal class RowOrder(rows: List<ListRow>) {
    private val order = rows.filter { it.stands != null || it is ListRow.OfLine }
    private val positions = order.indices.filter { order[it].stands != null }.groupBy { checkNotNull(order[it].stands) }
    private val lines = order.indices.filter { order[it] is ListRow.OfLine }.associateBy { (order[it] as ListRow.OfLine).item }
    private val parents = buildList<ListRow?> {
        val levels = mutableMapOf<Int, ListRow>()
        order.forEach { row ->
            add(levels[row.depth - 1])
            levels[row.depth] = row
        }
    }

    fun current(view: PartView): Int? {
        val curve = view.sketch.picked.lastOrNull { it is SketchItem.Curve } as? SketchItem.Curve
        return curve?.let(lines::get) ?: view.selection.rows.lastOrNull()?.let { positions[it]?.firstOrNull() }
    }

    fun chosen(view: PartView): Set<String> {
        val curves = view.sketch.picked.filterIsInstance<SketchItem.Curve>()
        if (curves.isNotEmpty()) return curves.mapNotNullTo(LinkedHashSet()) { lines[it]?.let { at -> order[at].key } }
        return view.selection.rows.flatMapTo(LinkedHashSet()) { pick ->
            val stands = when (pick) {
                is Selection.Regions -> Selection.Feature(pick.sketch)
                is Selection.SketchedPoints -> Selection.Feature(pick.sketch)
                else -> pick
            }
            positions[stands].orEmpty().map { order[it].key }
        }
    }

    fun at(index: Int): ListRow? {
        PanelWork.seen(ROW_LOOKUP)
        return order.getOrNull(index)
    }

    fun parent(index: Int) = parents[index]

    fun between(from: Selection, to: Selection) =
        range(positions[from]?.firstOrNull(), positions[to]?.firstOrNull()).mapNotNull { it.stands }

    fun between(from: SketchItem.Curve, to: SketchItem.Curve) =
        range(lines[from], lines[to]).filterIsInstance<ListRow.OfLine>().map { it.item }

    private fun range(from: Int?, to: Int?) =
        if (from == null || to == null) emptyList() else order.subList(minOf(from, to), maxOf(from, to) + 1)
}

internal const val ROW_LOOKUP = "RowLookup"

internal fun Session.rowStep(by: Int): ListRow? = view.shownRows.order.let { order ->
    order.current(view)?.let { order.at(it + by) }
}

/**
 * Picks every row drawn from the anchor to [row], as a Shift-click does in any file list, the rows already picked kept
 * too where [keeping] (Ctrl with Shift); rows inside folded elements are not drawn, so not in it. Without an anchor still
 * shown, [row] alone is picked and becomes the anchor.
 */
fun Session.pickRowsTo(row: Selection, keeping: Boolean) {
    val pickable = { picked: Selection -> pickedTogether(picked, row) }
    val range = view.shownRows.anchor?.let { view.shownRows.order.between(it, row) }.orEmpty()
    if (range.isEmpty()) view.shownRows.anchor = row
    val picked = range.ifEmpty { listOf(row) }.filter(pickable)
    val kept = if (keeping) view.selection.rows.filter { pickable(it) && it !in picked } else emptyList()
    view.select(rowsOf(kept + picked))
}

/** Picks the row [by] rows down or up from the last picked, which a Shift-click's range then starts from. */
fun Session.stepRow(by: Int) = chooseRow(checkNotNull(rowStep(by)))

internal fun Session.chooseRow(row: ListRow) {
    if (row is ListRow.OfLine) {
        pickLine(row, ranging = false, toggling = false)
    } else {
        val stands = checkNotNull(row.stands)
        clearLinePick()
        view.select(stands)
        view.shownRows.anchor = stands
    }
}

internal fun Session.clearLinePick() {
    view.shownRows.lineAnchor = null
    if (view.sketch.picked.isNotEmpty()) view.sketch.pick(null, adding = false)
}

internal fun Session.pickLine(row: ListRow.OfLine, ranging: Boolean, toggling: Boolean) {
    val shown = view.shownRows
    val mode = view.sketch
    val parent = Selection.Feature(row.sketch)
    if (view.selection != parent) view.select(parent)
    val start = shown.lineAnchor?.takeIf { it.sketch == row.sketch && it.item in mode.picked }?.item
        ?: mode.picked.lastOrNull() as? SketchItem.Curve
    val range = if (ranging && start != null) shown.order.between(start, row.item) else emptyList()
    shown.anchor = null
    if (range.isEmpty()) {
        shown.lineAnchor = row
        mode.pick(row.item, adding = toggling)
    } else {
        shown.lineAnchor = row.copy(item = checkNotNull(start))
        val kept = if (toggling) mode.picked - range.toSet() else emptyList()
        mode.pick(null, adding = false)
        mode.picked = kept + range.filterNot { it == row.item } + row.item
    }
}
