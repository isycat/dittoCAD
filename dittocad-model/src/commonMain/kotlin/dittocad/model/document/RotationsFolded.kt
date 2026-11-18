package dittocad.model.document

import dittocad.model.evaluation.featuresIn

/**
 * Rotations of faces that older files kept as elements of their own, folded into what made each face: a face's rotation
 * is an attribute of the element it belongs to, never an element. As read, each such element is already an extension or
 * cut of its face moved by nothing and rotated; where one feature made the face, nothing between the two reads or moves
 * the face, both stand in the same element, and the axis is there when that feature is made, the rotation goes into that feature's, in the order it
 * stood, so the face lies as it lay. Any other stays an extension or cut of the face, rotated.
 */
internal object RotationsFolded {
    fun of(part: Part): Part = part.features.fold(part) { so, rotated -> folded(so, rotated.id) ?: so }

    private fun folded(part: Part, id: FeatureId): Part? {
        val rotated = part.featureOrNull(id)?.takeIf { !it.suppressed && it.link == null } ?: return null
        val rotation = (rotated.definition as? FaceMoveFeature)?.onlyRotation() ?: return null
        val maker = featuresIn(rotation.face).singleOrNull()?.let(part::featureOrNull)
            ?.takeIf { it.link == null && it.element == rotated.element } ?: return null
        if (!foldsInto(part, maker, rotated, rotation)) return null
        return part.copy(features = part.features.filter { it.id != id }).updating(maker.id) {
            it.copy(faceRotations = it.faceRotations + rotation)
        }
    }

    /** Whether [rotation] of [rotated] lays its face as it lies when made by [maker] instead: nothing between moves or reads it. */
    private fun foldsInto(part: Part, maker: Feature, rotated: Feature, rotation: FaceRotation): Boolean {
        val (from, to) = part.features.indexOf(maker) to part.features.indexOf(rotated)
        val between = if (from in 0..to) part.features.subList(from + 1, to) else return false
        val axisFrom = rotation.about.faces.flatMap(::featuresIn) + listOfNotNull((rotation.about as? RotationAxis.Construction)?.feature)
        return between.none { rotation.face in it.definition.facesRead || rotation.face in it.definition.facesMoved } &&
            axisFrom.all { source -> source == maker.id || part.features.indexOfFirst { it.id == source } in 0 until from }
    }

    /** Its one rotation, where it moves its one face by nothing, on every body, and rotates it once. */
    private fun FaceMoveFeature.onlyRotation(): FaceRotation? =
        rotations.singleOrNull()?.takeIf { others.isEmpty() && body == null && it.body == null && distance.trim() == UNMOVED }
}

/** What a face rotated alone, read from an older file, is moved by. */
internal const val UNMOVED = "0 mm"
