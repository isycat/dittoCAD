package dittocad.model.evaluation

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId

/**
 * Elements and volumes of a part picked together, by id, as grouping and ungrouping take them. A member inside another
 * member element goes with it, so it is not moved on its own.
 */
data class Members(val elements: Set<ElementId> = emptySet(), val features: Set<FeatureId> = emptySet()) {
    val isEmpty: Boolean get() = elements.isEmpty() && features.isEmpty()
}
