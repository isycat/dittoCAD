package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/**
 * The faces [feature] reads, or moves, that no volume has now, whose makers are not merely suppressed (bringing those
 * back is a fix of its own): each a face gone with what made it, to be replaced by one the user picks.
 */
internal fun Session.goneFacesOf(feature: Feature): List<FaceReference> {
    val definition = feature.definition
    val faces = evaluation.bodies.values.flatMap { body -> body.faces.flatMap { listOf(it.name) + it.origins } }.toSet()
    return (definition.facesRead + definition.facesMoved).distinct().filter { reference ->
        FaceName(reference.value) !in faces && part.featureOrNull(makerOf(FaceName(reference.value)))?.suppressed != true
    }
}

/** The fixes that point [feature] at a face the user picks, in place of each face it reads that is gone. */
internal fun Session.replaceFaceFixes(feature: Feature): List<Fix> = goneFacesOf(feature).map { gone ->
    Fix("Pick a face in place of ${Names.ofFace(part, gone.value)}") {
        view.pickingFace = feature.id
        view.replacingFace = gone
    }
}

/** Points [feature] at [picked] wherever it read [gone]; a face of a tool volume is no volume's to read, and is refused. */
internal fun Session.replaceFace(feature: FeatureId, gone: FaceReference, picked: FaceKey) {
    view.pickingFace = null
    if (toolOf(picked.body) != null) return
    update(feature) { it.copy(definition = it.definition.repointing(gone, FaceReference(picked.face.name.value))) }
}
