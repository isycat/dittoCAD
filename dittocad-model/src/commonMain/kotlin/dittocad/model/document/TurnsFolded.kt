package dittocad.model.document

import dittocad.model.evaluation.featuresIn

/**
 * Turns of faces made as elements of their own before version 117, folded into what made each face. A Turn of a face one feature made, about a line fixed in numbers, goes into that feature's turns, in the
 * order it stood, where nothing between the two reads or moves the face, so the face lies as it lay. Any other stays.
 */
internal object TurnsFolded {
    fun of(part: Part): Part = part.features.fold(part) { so, turn -> folded(so, turn.id) ?: so }

    private fun folded(part: Part, id: FeatureId): Part? {
        val turn = part.featureOrNull(id)?.takeIf { !it.suppressed && it.link == null } ?: return null
        val definition = (turn.definition as? FaceTurnFeature)?.takeIf { it.about is TurnAxis.Fixed && it.body == null } ?: return null
        val maker = featuresIn(definition.face).singleOrNull()?.let(part::featureOrNull)
            ?.takeIf { it.link == null && it.definition !is FaceTurnFeature } ?: return null
        val (from, to) = part.features.indexOf(maker) to part.features.indexOf(turn)
        if (from < 0 || from > to) return null
        val between = part.features.subList(from + 1, to)
        if (between.any { definition.face in it.definition.facesRead || definition.face in it.definition.facesMoved }) return null
        return part.copy(features = part.features.filter { it.id != id }).updating(maker.id) {
            it.copy(faceTurns = it.faceTurns + definition)
        }
    }
}
