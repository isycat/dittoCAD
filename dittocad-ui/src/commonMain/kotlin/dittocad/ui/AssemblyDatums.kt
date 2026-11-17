package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.sourceOf
import dittocad.model.evaluation.transformedBy

/**
 * Every part's construction planes, lines and points as the document looked at whole draws them, where each part stands,
 * a mirror image's reflected with it; each by a key naming its part and its feature ([assemblyDatumKey]). Shown and
 * clicked while a pattern or a mirror of parts waits for its plane or line, as a part's own are while one of its
 * features waits.
 */
internal fun Session.assemblyDatums(): Map<FeatureId, DatumGeometry> = document.parts.flatMap { part ->
    val made = document.part(document.sourceOf(part.id))
    val placed = Joining.placementOf(document, part.id)
    resultOf(part.id).evaluation.datums.filterKeys { id -> made.features.any { it.id == id && !it.suppressed } }
        .map { (id, geometry) -> assemblyDatumKey(part.id, id) to geometry.transformedBy(placed) }
}.toMap()

/** The key [assemblyDatums] gives feature [feature] of part [part]. */
internal fun assemblyDatumKey(part: PartId, feature: FeatureId) = FeatureId("${part.value}/${feature.value}")
