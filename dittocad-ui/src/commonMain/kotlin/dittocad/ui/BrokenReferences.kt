package dittocad.ui

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.faceLinks
import dittocad.model.evaluation.faces
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/**
 * The faces [feature] reads, or moves, that no volume has now, whose makers are not merely suppressed (bringing those
 * back is a fix of its own): each a face gone with what made it, to be replaced by one the user picks.
 */
internal fun Session.goneFacesOf(feature: Feature): List<FaceReference> {
    val definition = feature.definition
    val faces = evaluation.bodies.values.flatMap { body -> body.faces.flatMap { listOf(it.name) + it.origins } }.toSet()
    // A face read by link is found again by its link ([goneLinksOf]).
    val linked = feature.faceLinks.map { FaceReference(it.made) }.toSet()
    return (definition.facesRead + definition.facesMoved).distinct().filter { reference ->
        reference !in linked && FaceName(reference.value) !in faces && !suppressedMaker(reference.value)
    }
}

/**
 * The faces [feature] is found by, by link, that no volume has now, whose makers are not merely suppressed: a face it
 * extrudes or runs up to, reflects or cuts in, or a plane or axis of it a sketch is drawn on; each to be replaced by one
 * the user picks.
 */
internal fun Session.goneLinksOf(feature: Feature): List<FaceLink> = feature.faceLinks.distinct().filter { link ->
    link.faces(evaluation.bodies).isEmpty() && !suppressedMaker(link.made) && part.featureOrNull(link.body.creator)?.suppressed != true &&
        feature.definition.relinking(link, FaceLink(link.body, link.made + MOVED)) != feature.definition
}

// Any name no face has: a definition that changes on being relinked from a link to it holds that link.
private const val MOVED = "#moved"

private fun Session.suppressedMaker(face: String) = part.featureOrNull(makerOf(FaceName(face)))?.suppressed == true

/** The fixes that point [feature] at a face the user picks, in place of each face it reads, or is linked to, that is gone. */
internal fun Session.replaceFaceFixes(feature: Feature): List<Fix> = goneFacesOf(feature).map { gone ->
    Fix("Pick a face in place of ${Names.ofFace(part, gone.value)}") {
        view.pickingFace = feature.id
        view.replacingFace = gone
    }
} + goneLinksOf(feature).map { gone ->
    Fix("Pick a face in place of ${Names.ofFace(part, gone.made)}") {
        view.pickingFace = feature.id
        view.replacingLink = gone
    }
}

/** Puts [picked] in place of the gone face [feature] is waiting to have replaced, if it is; whether it was. */
internal fun Session.replacedWith(feature: FeatureId, picked: FaceKey): Boolean {
    val face = view.replacingFace
    val link = view.replacingLink
    when {
        face != null -> replaceFace(feature, face, picked)
        link != null -> relinkFace(feature, link, picked)
        else -> return false
    }
    return true
}

/** Links [feature] to [picked] wherever it was linked to [gone]; a face of a tool volume is no volume's, and is refused. */
internal fun Session.relinkFace(feature: FeatureId, gone: FaceLink, picked: FaceKey) {
    view.pickingFace = null
    if (toolOf(picked.body) != null) return
    val link = linkTo(BodyId(picked.body), picked.face.name)
    update(feature) { it.copy(definition = it.definition.relinking(gone, link)) }
}

/** Points [feature] at [picked] wherever it read [gone]; a face of a tool volume is no volume's to read, and is refused. */
internal fun Session.replaceFace(feature: FeatureId, gone: FaceReference, picked: FaceKey) {
    view.pickingFace = null
    if (toolOf(picked.body) != null) return
    update(feature) { it.copy(definition = it.definition.repointing(gone, FaceReference(picked.face.name.value))) }
}
