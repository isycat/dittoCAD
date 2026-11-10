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

/** What [picked] shows in the view: its bodies ([bodiesOf]) and its construction geometry ([datumsOf]). */
fun PartView.shownBy(picked: Selection): Showing = Showing(bodiesOf(picked), datumsOf(picked))

/** The construction geometry [picked] is or holds: a picked feature's, or that of every feature in a picked element or part. */
fun PartView.datumsOf(picked: Selection): Set<FeatureId> {
    val part = session.part
    val datums = session.evaluation.datums.keys
    val placed = when (picked) {
        is Selection.Feature -> setOf(picked.id)
        is Selection.Element -> part.within(picked.id).let { inside -> part.features.filter { it.element in inside }.map { it.id } }
        is Selection.Part -> if (picked.id == session.active) part.features.map { it.id } else emptyList()
        else -> emptyList()
    }
    return placed.filter { it in datums }.toSet()
}
