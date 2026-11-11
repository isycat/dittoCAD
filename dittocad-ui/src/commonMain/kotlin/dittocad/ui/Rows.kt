package dittocad.ui

/** [selection] as the rows of the elements panel it picks: itself, or each of several. */
val Selection.rows: List<Selection> get() = if (this is Selection.Rows) rows else listOf(this)

/** [rows] as one selection: nothing, the one row, or several together. */
fun rowsOf(rows: List<Selection>): Selection = when (rows.size) {
    0 -> Selection.Empty
    1 -> rows.single()
    else -> Selection.Rows(rows)
}

/** [current] with [row] added, or taken out where it is already picked: a click with Ctrl in the elements panel. */
fun toggledRow(current: Selection, row: Selection): Selection {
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
