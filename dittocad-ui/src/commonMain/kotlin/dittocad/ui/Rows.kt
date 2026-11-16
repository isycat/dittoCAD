package dittocad.ui

import dittocad.model.document.FeatureId

/** [selection] as the rows of the elements panel it picks: itself, or each of several. */
val Selection.rows: List<Selection> get() = if (this is Selection.Rows) rows else listOf(this)

/** [rows] as one selection: nothing, the one row, or several together. */
fun rowsOf(rows: List<Selection>): Selection = when (rows.size) {
    0 -> Selection.Empty
    1 -> rows.single()
    else -> Selection.Rows(rows)
}

/**
 * [current] with [row] added, or taken out where it is already picked: a click with Ctrl in the elements panel. A row of
 * construction geometry, which [isDatum] tells, joins faces, edges and vertices picked on the model, as a click on it in
 * the view does (owner report 520: a face and a plane, for where they meet).
 */
fun toggledRow(current: Selection, row: Selection, isDatum: (FeatureId) -> Boolean = { false }): Selection {
    val picks = current.picks
    val datum = (row as? Selection.Feature)?.id?.takeIf(isDatum)
    val onModel = picks.faces.size + picks.edges.size + picks.vertices.size
    if (datum != null && onModel > 0) {
        val datums = if (datum in picks.datums) picks.datums - datum else picks.datums + datum
        return picked(picks.faces, picks.edges, picks.vertices, datums)
    }
    val now = current.rows.filter { it is Selection.Element || it is Selection.Feature }
    return rowsOf(if (row in now) now - row else now + row)
}

/** Several rows in words: "2 elements, 1 volume". */
fun rowsInWords(selection: Selection.Rows): String = listOf(
    selection.rows.count { it is Selection.Element } to ("element" to "elements"),
    selection.rows.count { it !is Selection.Element } to ("volume" to "volumes"),
).filter { it.first > 0 }.joinToString(", ") { (count, words) -> "$count ${if (count == 1) words.first else words.second}" }

/** [rows] that the part still has: elements and volumes an edit took away are let go. */
internal fun Session.stillThere(rows: Selection.Rows): Selection = rowsOf(
    rows.rows.filter { row ->
        when (row) {
            is Selection.Feature -> part.features.any { it.id == row.id }
            is Selection.Element -> part.elements.any { it.id == row.id }
            else -> false
        }
    },
)

/** "element 1", or the next number no element of the part is named. */
fun Session.newElementName(): String {
    val taken = part.elements.map { it.name }.toSet()
    return generateSequence(1) { it + 1 }.map { "$ELEMENT $it" }.first { it !in taken }
}
