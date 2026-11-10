package dittocad.model.evaluation

import dittocad.kernel.construct.ExtrusionRoles
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * [face] pressed or pulled by [distance], as a feature added to [element], or to the part when that is null: the face
 * alone moves, a piece a later feature split as much as a whole face, and only on [body] where that is named, as for a
 * face whose name a split left on several pieces. Returns the part and the new feature's id.
 */
fun Part.pressingOrPulling(face: FaceName, distance: String, element: ElementId? = null, body: BodyId? = null): Pair<Part, FeatureId> =
    adding(PRESS_PULL, FeatureDefinition.PressPull(FaceReference(face.value), distance, body), element = element)

/**
 * The press-pull whose moved face [face] is, its end away from where it started, so dragging that face again changes
 * that press-pull's distance rather than adding another; null for any other face.
 */
fun Part.pressPullMoving(face: FaceName): FeatureId? {
    val maker = makerOf(face)
    val base = baseOf(face).value
    return features.firstOrNull { feature ->
        feature.id == maker &&
            feature.definition is FeatureDefinition.PressPull &&
            base in listOf(ExtrusionRoles.TOP, ExtrusionRoles.BOTTOM).map { "${maker.value}.$it" }
    }?.id
}

private const val PRESS_PULL = "press-pull"
