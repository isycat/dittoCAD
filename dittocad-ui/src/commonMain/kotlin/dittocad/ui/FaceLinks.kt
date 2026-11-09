package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.extrudingFace
import dittocad.model.evaluation.isLinked
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.unlinked
import dittocad.viewport.FaceKey

/** The flat face of a body picked on its own, which a volume can be extruded from; null for anything else. */
internal fun Session.flatFacePicked(): FaceKey? =
    (view.selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { it.face.surface is Plane && toolOf(it.body) == null }

/**
 * Extrudes [face] [DEPTH] out along its outward normal as a new volume, in the element being edited, linked to the face
 * by how it was made, so it follows the face through edits and waits while an edit makes it vanish; selects it.
 */
fun Session.extrudeFrom(face: FaceKey) {
    val (linked, id) = part.extrudingFace(linkTo(BodyId(face.body), face.face.name), DEPTH, element = view.editing)
    val name = freeName(EXTRUSION, part.features.map { it.name })
    change(linked.updating(id) { it.copy(name = name) })
    view.select(Selection.Feature(id))
}

/** The outline [feature] swept in the last evaluation, where it is an extrusion of a face that was there. */
fun Session.sweptBy(feature: FeatureId): ProfileDefinition.Frozen? = (evaluation.outcomes[feature] as? FeatureOutcome.Done)?.swept

/** Whether [feature] is an extrusion that follows a face. */
fun Session.isLinked(feature: FeatureId): Boolean = part.features.any { it.id == feature } && part.isLinked(feature)

/** Whether [element], or an element inside it, holds an extrusion that follows a face. */
fun Session.hasLinks(element: ElementId): Boolean = linkedIn(element).isNotEmpty()

/** Whether [feature]'s link can be cut now: it follows a face that is there, whose outline it can keep. */
fun Session.canUnlink(feature: FeatureId): Boolean = isLinked(feature) && sweptBy(feature) != null

/** Whether a link of [element]'s, or of an element inside it, can be cut now. */
fun Session.canUnlink(element: ElementId): Boolean = linkedIn(element).any { sweptBy(it) != null }

private fun Session.linkedIn(element: ElementId): List<FeatureId> {
    val inside = part.within(element)
    return part.features.filter { it.element in inside && part.isLinked(it.id) }.map { it.id }
}

/**
 * Cuts [feature]'s link: it keeps the outline it sweeps now and no longer follows the face. Nothing changes where it
 * sweeps none now, its face being gone: there is no outline to keep.
 */
fun Session.unlink(feature: FeatureId) {
    part.unlinked(feature, evaluation)?.let(::change)
}

/** Cuts the links of every extrusion in [element] and the elements inside it, each keeping the outline it sweeps now. */
fun Session.unlink(element: ElementId) = change(part.unlinked(element, evaluation))

/**
 * What a link names, in the part's own words: the face that [link]'s maker made, and the body it lies on, each by the
 * name of the feature that made it.
 */
fun Session.describe(link: FaceLink): String {
    val maker = part.features.firstOrNull { it.id == FeatureId(link.made.substringBefore('.')) }?.name
    val body = part.features.firstOrNull { it.id == link.body.creator }?.name
    return when {
        maker == null || body == null -> "a face that is gone"
        maker == body -> "a face of $body"
        else -> "a face $maker made on $body"
    }
}

private const val EXTRUSION = "extrusion"
