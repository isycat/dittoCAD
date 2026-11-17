package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.MIRROR_IMAGE
import dittocad.model.evaluation.isMirrorImage
import dittocad.model.evaluation.sourceOf

/**
 * Every part's construction planes, lines and points as the document looked at whole draws them, where each part stands,
 * a mirror image's reflected with it; each by a key naming its part and its feature ([assemblyDatumKey]). Shown and
 * clicked while a pattern or a mirror of parts waits for its plane or line, as a part's own are while one of its
 * features waits.
 */
internal fun Session.assemblyDatums(): Map<FeatureId, DatumGeometry> = document.parts.flatMap { part ->
    val made = document.part(document.sourceOf(part.id))
    val placed = Joining.placementOf(document, part.id)
    val at = if (document.isMirrorImage(part.id)) placed after MIRROR_IMAGE else placed
    resultOf(part.id).evaluation.datums.filterKeys { id -> made.features.any { it.id == id && !it.suppressed } }
        .map { (id, geometry) -> assemblyDatumKey(part.id, id) to geometry.movedBy(at) }
}.toMap()

/** The key [assemblyDatums] gives feature [feature] of part [part]. */
internal fun assemblyDatumKey(part: PartId, feature: FeatureId) = FeatureId("${part.value}/${feature.value}")

/** This construction geometry moved by [transform]. */
private fun DatumGeometry.movedBy(transform: Transform): DatumGeometry = when (this) {
    is DatumGeometry.Plane -> DatumGeometry.Plane(frame.transformed(transform))
    is DatumGeometry.Line -> DatumGeometry.Line(transform.point(origin), transform.direction(direction).normalized(), ray)
    is DatumGeometry.Point -> DatumGeometry.Point(transform.point(at))
}
