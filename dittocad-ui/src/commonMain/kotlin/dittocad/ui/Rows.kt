package dittocad.ui

import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureId

/** [selection] as the rows of the elements panel it picks: itself, or each of several. */
val Selection.rows: List<Selection> get() = if (this is Selection.Rows) rows else listOf(this)

/**
 * Each thing [this] picks, one by one, however it was picked: the rows of several picked in the elements panel, each
 * volume of several picked on the model. What acts on what is selected reads it through this, so it acts on all of it,
 * never only on what is picked alone (docs/ux-standards.md, "Every action takes the whole selection").
 */
val Selection.items: List<Selection> get() = rows.flatMap { row ->
    if (row is Selection.Bodies) row.ids.map(Selection::Body) else listOf(row)
}

/**
 * Whether the elements panel shows [row] selected for this selection: one of its [rows], or a sketch whose regions are
 * picked; asked by every row as the selection changes, with nothing made to ask it.
 */
fun Selection.showsRow(row: Selection): Boolean = when (this) {
    is Selection.Rows -> row in rows || (row is Selection.Feature && rows.any { it is Selection.Regions && it.sketch == row.id })
    is Selection.Regions -> row is Selection.Feature && row.id == sketch
    is Selection.SketchedPoints -> row is Selection.Feature && row.id == sketch
    else -> row == this
}

/** [rows] as one selection: nothing, the one row, or several together. */
fun rowsOf(rows: List<Selection>): Selection = when (rows.size) {
    0 -> Selection.Empty
    1 -> rows.single()
    else -> Selection.Rows(rows)
}

/**
 * [current] with [row] added, or taken out where it is already picked: a click with Ctrl in the elements panel. A row of
 * construction geometry, which [isDatum] tells, joins faces, edges and vertices picked on the model, as a click on it in
 * the view does (regression case 520: a face and a plane, for where they meet). A profile, which [isProfile] tells, joins the
 * other profiles picked and the faces and edges picked on the model beside them, to sweep together (owner, 2026-11-20).
 */
fun toggledRow(
    current: Selection,
    row: Selection,
    isDatum: (FeatureId) -> Boolean = { false },
    isProfile: (Selection) -> Boolean = { false },
): Selection {
    val picks = current.picks
    val datum = (row as? Selection.Feature)?.id?.takeIf(isDatum)
    val onModel = picks.faces.size + picks.edges.size + picks.vertices.size
    if (datum != null && onModel > 0) {
        val datums = if (datum in picks.datums) picks.datums - datum else picks.datums + datum
        return picked(picks.faces, picks.edges, picks.vertices, datums)
    }
    if (isProfile(row) && current.rows.any { isProfile(it) || it.picks.each().isNotEmpty() }) {
        val kept = current.rows.filter { isProfile(it) || it.picks.each().isNotEmpty() }
        return rowsOf(if (row in kept) kept - row else kept + row)
    }
    val now = current.rows.filter { pickedTogether(it, row) }
    return rowsOf(if (row in now) now - row else now + row)
}

/**
 * Whether rows [a] and [b] can be picked together in a list, Ctrl or Shift held: rows of one part (its elements and
 * volumes), the document's parts and assemblies, or the pieces of a split. A row of another kind of these replaces them.
 */
fun pickedTogether(a: Selection, b: Selection): Boolean = rowRealm(a) != null && rowRealm(a) == rowRealm(b)

private fun rowRealm(row: Selection): Int? = when (row) {
    is Selection.Element, is Selection.Feature -> 0
    is Selection.Part, is Selection.Assembly -> 1
    is Selection.Body, is Selection.Bodies -> 2
    else -> null
}

/** Several rows in words: "2 elements, 1 volume", "1 volume, 1 face". */
fun rowsInWords(selection: Selection.Rows): String {
    val onModel = selection.rows.filter { it.picks.let { picks -> picks.faces.size + picks.edges.size + picks.vertices.size > 0 } }
    val picks = onModel.map { it.picks }
    return listOf(
        selection.rows.count { it is Selection.Element } to ("element" to "elements"),
        // Parts are parts, and assemblies assemblies, never volumes (report 620).
        selection.rows.count { it is Selection.Part } to ("part" to "parts"),
        selection.rows.count { it is Selection.Assembly } to ("assembly" to "assemblies"),
        selection.rows.count { it !is Selection.Element && it !is Selection.Part && it !is Selection.Assembly && it !in onModel } to
            ("volume" to "volumes"),
        picks.sumOf { it.faces.size } to ("face" to "faces"),
        picks.sumOf { it.edges.size } to ("edge" to "edges"),
        picks.sumOf { it.vertices.size } to ("vertex" to "vertices"),
    ).filter { it.first > 0 }.joinToString(", ") { (count, words) -> "$count ${if (count == 1) words.first else words.second}" }
}

/**
 * The volume [selection] holds, with what is clicked with Ctrl beside it kept with it (a volume and the face to mirror
 * it in): a volume picked alone, a body or a feature that made one, or the first of two rows, the second faces, edges,
 * vertices or construction geometry; null where no volume is held so.
 */
internal fun Session.volumeHeld(selection: Selection): Selection? = when (selection) {
    is Selection.Body -> selection
    is Selection.Feature -> selection.takeIf {
        it.id !in evaluation.datums && part.featureOrNull(it.id)?.definition !is ConstructionFeature &&
            evaluation.featureBodies[it.id].orEmpty().isNotEmpty()
    }
    is Selection.Rows -> selection.rows.takeIf { it.size == 2 && heldBeside(it[1]) != null }?.first()?.let { volumeHeld(it) }
    else -> null
}

/**
 * [selection], which holds a volume, with what is picked beside it as [change] makes it: the volume alone where nothing
 * is left beside it.
 */
internal fun Session.besideVolume(selection: Selection, change: (Selection.Mixed) -> Selection): Selection {
    val volume = checkNotNull(volumeHeld(selection))
    val now = (selection as? Selection.Rows)?.rows?.get(1)?.let(::heldBeside) ?: Selection.Mixed(emptyList(), emptyList(), emptyList())
    val next = change(now)
    return if (next == Selection.Empty) volume else Selection.Rows(listOf(volume, next))
}

// The faces, edges, vertices and construction geometry [row] picks beside a volume; null for a row of anything else.
private fun Session.heldBeside(row: Selection): Selection.Mixed? = when (row) {
    is Selection.Faces, is Selection.Edges, is Selection.Vertices, is Selection.Mixed -> row.picks
    is Selection.Feature -> row.takeIf {
        it.id in evaluation.datums
    }?.let { Selection.Mixed(emptyList(), emptyList(), emptyList(), listOf(it.id)) }
    else -> null
}

/**
 * Whether this is rows with faces, edges or vertices picked on the model among them, as a volume and the face to mirror
 * it in: what acts on volumes whole, Move, Group, Delete, would leave those picks out, so it is not offered.
 */
val Selection.picksOnModel: Boolean get() = this is Selection.Rows && rows.any { it.picks.each().isNotEmpty() }

/** [rows] that the part still has: elements and volumes an edit took away are let go. */
internal fun Session.stillThere(rows: Selection.Rows): Selection = rowsOf(
    rows.rows.filter { row ->
        when (row) {
            is Selection.Feature -> row.id in part.featurePlaces
            is Selection.Element -> row.id in part.elementsById
            else -> false
        }
    },
)

/** "element 1", or the next number no element of the part is named. */
fun Session.newElementName(): String {
    val taken = part.elements.map { it.name }.toSet()
    return generateSequence(1) { it + 1 }.map { "$ELEMENT $it" }.first { it !in taken }
}
