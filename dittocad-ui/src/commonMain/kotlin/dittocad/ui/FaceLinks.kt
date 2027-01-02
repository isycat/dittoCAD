// It names a face's edges to the part's features where its solid stands ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.extrudingFace
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart

/** The flat face of a body picked on its own, which a volume can be extruded from; null for anything else. */
internal fun Session.flatFacePicked(): FaceKey? =
    (view.selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { it.isOn(Plane::class) && toolOf(it.body) == null }

/**
 * The flat face of a body picked, with the edges picked along with it, if any, which the face can be swept along; null
 * where no one flat face is picked, or a corner or construction is picked with it.
 */
internal fun Session.faceToSweep(): Pair<FaceKey, List<EdgeReference>>? {
    val picks = view.selection.picks.takeIf { it.vertices.isEmpty() && it.datums.isEmpty() } ?: return null
    val face = picks.faces.singleOrNull()?.takeIf { it.isOn(Plane::class) && toolOf(it.body) == null } ?: return null
    return face to picks.edges.mapNotNull(::edgeReferenceOf)
}

/**
 * Sweeps [face] along the part's [edges] as a new volume, in the innermost element holding the face, linked to it by
 * how it was made so it follows the face through edits; selects it. With no edges given, it waits for the edges or a
 * sketch's curves clicked next, and is taken back if the wait ends with none ([stopPickingCurves]).
 */
fun Session.sweepFrom(face: FaceKey, edges: List<EdgeReference>) {
    val link = linkTo(BodyId(face.body), face.name)
    val definition = SweepFeature(ProfileDefinition.Face(link), PathReference.Edges(edges))
    val level = part.levelFor(definition, view.editing, evaluation)
    val (next, id) = part.made(freeName(Sweep.SWEEP.noun, part.features.map { it.name }), definition, level)
    change(next)
    if (!part.isWithin(level, view.editing)) view.enter(level)
    if (edges.isNotEmpty()) return made(id)
    // With nothing to run along yet it cannot be made, and stays, selected, to be given its path: not refused as made.
    view.select(Selection.Feature(id))
    view.pickingCurves = CurvePicking(id, madeAt = historyLength)
}

/** Whether [face] has a straight edge to revolve about: the one edge picked with it, else one of its own. */
internal fun revolvable(face: FaceKey, picked: List<EdgeReference>) =
    if (picked.isEmpty()) face.face.edges.any { it.curve is Line } else picked.size == 1

/**
 * The straight edge [face] is revolved about: the one picked with it, else the first straight edge bounding it, named
 * by the face beside it there; null where neither is there. Read off the face's own edges, never every edge shown.
 */
internal fun Session.revolveAxisOf(face: FaceKey, picked: List<EdgeReference>): EdgeReference? {
    if (picked.isNotEmpty()) return picked.singleOrNull()
    val edge = face.face.edges.firstOrNull { it.curve is Line } ?: return null
    val beside = scene.body(face.body)?.body?.faces
        ?.firstOrNull { it.name != face.name && edge in it.edges } ?: return null
    return edgeReferenceOf(EdgeKey(face.body, edge, setOf(face.name, beside.name)))
}

/**
 * Revolves [face] a full turn about [axis], a straight edge, as a new volume in the innermost element holding the face,
 * linked to the face by how it was made so it follows the face through edits; selects it (a face
 * offers Revolve as a sketch's profile does).
 */
fun Session.revolveFrom(face: FaceKey, axis: EdgeReference) {
    val link = linkTo(BodyId(face.body), face.name)
    val definition = RevolveFeature(ProfileDefinition.Face(link), RevolveAxis.About(RotationAxis.Edge(axis)))
    val level = part.levelFor(definition, view.editing, evaluation)
    val (next, id) = part.made(freeName(Sweep.REVOLVE.noun, part.features.map { it.name }), definition, level)
    change(next)
    if (!part.isWithin(level, view.editing)) view.enter(level)
    made(id)
}

/**
 * Extrudes [face] [DEPTH] out along its outward normal as a new volume, in the innermost element holding the face
 * ([levelFor], regression case 450), linked to the face by how it was made, so it follows the face through edits and waits
 * while an edit makes it vanish; selects it.
 */
fun Session.extrudeFrom(face: FaceKey) {
    val link = linkTo(BodyId(face.body), face.name)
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
fun Session.describe(link: FaceLink): String = resultOf(active).describe(link)

internal fun Session.PartResult.linkedBodyName(id: BodyId): String? =
    part.featureOrNull(id.creator)?.let { Names.ofBody(part, id, evaluation.derived, evaluation) }

internal fun Session.PartResult.describe(link: FaceLink): String {
    val maker = part.featureOrNull(makerOf(FaceName(link.made)))?.name
    val body = linkedBodyName(link.body)
    // Named by its side where it has one, as a person says it: "the top face of plate".
    val face = sideOf(link)?.let { Language.spoken.theFace(it) } ?: Language.spoken.aFace()
    return when {
        maker == null || body == null -> Language.spoken.aFaceNotThereNow()
        maker == body -> "$face of $body"
        else -> Language.spoken.madeOn(face, maker, body)
    }
}

private const val EXTRUSION = "extrusion"
