package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.extrudingFace
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** The flat face of a body picked on its own, which a volume can be extruded from; null for anything else. */
internal fun Session.flatFacePicked(): FaceKey? =
    (view.selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { it.face.surface is Plane && toolOf(it.body) == null }

/**
 * Extrudes [face] [DEPTH] out along its outward normal as a new volume, in the innermost element holding the face
 * ([levelFor], owner report 450), linked to the face by how it was made, so it follows the face through edits and waits
 * while an edit makes it vanish; selects it.
 */
fun Session.extrudeFrom(face: FaceKey) {
    val link = linkTo(BodyId(face.body), face.face.name)
    val level = part.levelFor(ExtrudeFeature(ProfileDefinition.Face(link), DEPTH), view.editing, evaluation)
    val (linked, id) = part.extrudingFace(link, DEPTH, element = level)
    val name = freeName(EXTRUSION, part.features.map { it.name })
    change(linked.updating(id) { it.copy(name = name) })
    if (!part.isWithin(level, view.editing)) view.enter(level)
    made(id)
}

/** The outline [feature] swept in the last evaluation, where it is an extrusion of a face that was there. */
fun Session.sweptBy(feature: FeatureId): ProfileDefinition.Frozen? = (evaluation.outcomes[feature] as? FeatureOutcome.Done)?.swept

/**
 * What a link names, in the part's own words: the face that [link]'s maker made, and the body it lies on, each by the
 * name of the feature that made it.
 */
fun Session.describe(link: FaceLink): String {
    val maker = part.featureOrNull(makerOf(FaceName(link.made)))?.name
    val body = part.featureOrNull(link.body.creator)?.let { bodyName(this, link.body.value) }
    // Named by its side where it has one, as a person says it: "the top face of plate".
    val face = sideOf(link)?.let { "the $it face" } ?: "a face"
    return when {
        maker == null || body == null -> "a face not there now"
        maker == body -> "$face of $body"
        else -> "$face $maker made on $body"
    }
}

private const val EXTRUSION = "extrusion"
