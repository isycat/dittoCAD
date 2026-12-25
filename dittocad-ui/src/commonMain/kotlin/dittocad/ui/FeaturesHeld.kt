package dittocad.ui

import dittocad.model.document.FeatureId

/** The construction geometry [picked] is or holds: a picked feature's, or that of every feature in a picked element or part. */
fun PartView.datumsOf(picked: Selection): Set<FeatureId> =
    session.evaluation.datums.keys.let { datums -> featuresOf(picked).filterTo(LinkedHashSet()) { it in datums } }

/** The sketches [picked] is or holds, as [datumsOf] finds construction geometry. */
fun PartView.sketchesOf(picked: Selection): Set<FeatureId> =
    session.evaluation.sketches.keys.let { sketches -> featuresOf(picked).filterTo(LinkedHashSet()) { it in sketches } }

/** The features [picked] is or holds, of the part looked at. */
private fun PartView.featuresOf(picked: Selection): Collection<FeatureId> {
    val part = session.part
    return when (picked) {
        is Selection.Feature -> setOf(picked.id)
        is Selection.Element -> part.within(picked.id).let { inside -> part.features.filter { it.element in inside }.map { it.id } }
        is Selection.Part -> if (picked.id == session.seenAs || picked.id == session.active) part.features.map { it.id } else emptyList()
        is Selection.Regions -> listOf(picked.sketch)
        is Selection.Rows -> picked.rows.flatMap { featuresOf(it) }
        else -> emptyList()
    }
}
