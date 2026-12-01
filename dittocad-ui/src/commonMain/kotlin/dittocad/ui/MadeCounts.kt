package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** The faces [feature] made as they stand, a round of a file's solid its blend holds among them: what its inspector counts. */
internal fun facesMadeBy(session: Session, feature: FeatureId): List<FaceKey> = highlightedFaces(session, Selection.Feature(feature))

/**
 * The rounds of files' solids that [features] hold ([ownerOf]): named after the solids, found among the faces their
 * makers made, never among every face drawn.
 */
internal fun heldBy(session: Session, features: Set<FeatureId>): List<FaceKey> {
    val held = features.flatMapTo(HashSet()) { (session.evaluation.outcomes[it] as? FeatureOutcome.Done)?.held?.keys.orEmpty() }
    if (held.isEmpty()) return emptyList()
    return MadeFaces.of(session.view.shown).of(held.mapTo(HashSet()) { makerOf(it) })
        .filter { it.mesh.face.name in held }.map { it.key }
}
