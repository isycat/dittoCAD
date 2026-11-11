package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId

/** What something shows in the view, to hide or show together: [bodies], and construction geometry by the [datums] placing it. */
data class Showing(val bodies: Set<BodyId> = emptySet(), val datums: Set<FeatureId> = emptySet()) {
    fun isEmpty(): Boolean = bodies.isEmpty() && datums.isEmpty()
}

/** Whether all [shown] holds is hidden; nothing, where it holds nothing. */
fun PartView.isHidden(shown: Showing): Boolean =
    !shown.isEmpty() && hidden.containsAll(shown.bodies) && hiddenDatums.containsAll(shown.datums)

/** What [picked] shows in the view, hidden or not: its bodies ([PartView.holds]) and its construction geometry ([datumsOf]). */
fun PartView.shownBy(picked: Selection): Showing = Showing(holds(picked), datumsOf(picked))

/**
 * Hides all [shown] holds, or shows it all where all of it is hidden: one press always leaves it alike, a selection
 * partly shown hidden whole (owner report 264). What the hide key and every row's hide button do.
 */
fun PartView.toggleHidden(shown: Showing) = setHidden(shown, !isHidden(shown))

/** The construction geometry [picked] is or holds: a picked feature's, or that of every feature in a picked element or part. */
fun PartView.datumsOf(picked: Selection): Set<FeatureId> {
    val part = session.part
    val datums = session.evaluation.datums.keys
    val placed = when (picked) {
        is Selection.Feature -> setOf(picked.id)
        is Selection.Element -> part.within(picked.id).let { inside -> part.features.filter { it.element in inside }.map { it.id } }
        is Selection.Part -> if (picked.id == session.active) part.features.map { it.id } else emptyList()
        is Selection.Rows -> picked.rows.flatMap { datumsOf(it) }
        else -> emptyList()
    }
    return placed.filter { it in datums }.toSet()
}

/**
 * The bodies [picked] holds, hidden or not: those of its picked faces, the bodies picked, those a picked feature
 * made or changed, those the features of a picked element and the elements in it made or changed, or a part's.
 * What hiding and showing act on, so a selection wholly hidden is shown again by the same means.
 */
fun PartView.holds(picked: Selection): Set<BodyId> = when (picked) {
    Selection.Empty, is Selection.Edges, is Selection.Vertices -> emptySet()
    is Selection.Faces -> picked.faces.mapTo(HashSet()) { BodyId(it.body) }
    is Selection.Mixed -> picked.faces.mapTo(HashSet()) { BodyId(it.body) }
    is Selection.Body -> setOf(picked.id)
    is Selection.Bodies -> picked.ids.toSet()
    is Selection.Feature -> bodiesByMaker[picked.id].orEmpty()
    is Selection.Element -> session.part.within(picked.id).let { inside ->
        session.part.features.filter { it.element in inside }.flatMapTo(HashSet()) { bodiesByMaker[it.id].orEmpty() }
    }
    is Selection.Part -> drawing.bodiesOf(picked.id)
    is Selection.Rows -> picked.rows.flatMapTo(HashSet()) { holds(it) }
}
