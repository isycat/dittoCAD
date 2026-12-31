package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.DatumGeometry

// What the cut tool takes as what it cuts with, picked on the model or as a row of the elements panel.

/** The cutter row [row] of the elements panel is: a construction plane, or a sketch; null for anything else. */
internal fun Session.rowCutter(row: Selection): Cutter? {
    val id = (row as? Selection.Feature)?.id ?: return null
    return planeCutter(id) ?: id.takeIf { part.featureOrNull(it)?.definition is SketchFeature }?.let(Cutter::OnProfile)
}

// An image lies in a plane and cuts nothing.
internal fun Session.planeCutter(id: FeatureId): Cutter? =
    id.takeIf { (evaluation.datums[it] as? DatumGeometry.Plane)?.image == null && evaluation.datums[it] is DatumGeometry.Plane }?.let(Cutter::OnPlane)

/** The cutter [pick] on the model is: a construction plane, or a flat face of a volume; null for anything else. */
internal fun Session.cutterOf(pick: Pick?): Cutter? = when (pick) {
    is Pick.OnDatum -> planeCutter(pick.feature)
    is Pick.OnFace -> pick.key.takeIf { it.isOn(Plane::class) && toolOf(it.body) == null }?.let(Cutter::OnFace)
    else -> null
}

/** Has the open cut tool cut with what [pick] on the model is; false, nothing changed, where it is nothing to cut with. */
internal fun Session.cutWithPick(pick: Pick?): Boolean = cutterOf(pick)?.let(::cutWith) != null

/** Has the open cut tool cut with what row [row] stands for; false, nothing changed, where it is not open or it is nothing to cut with. */
internal fun Session.cutWithRow(row: Selection): Boolean = view.cut != null && rowCutter(row)?.let(::cutWith) != null
