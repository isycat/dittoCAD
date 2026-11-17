package dittocad.ui

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.followedOriginalOf
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey

/** The faces picked, where they are faces of the model a press or pull moves, none of a tool's; null where none are. */
internal fun Session.facesToMove(): List<FaceKey>? =
    (view.selection as? Selection.Faces)?.faces?.takeIf { faces -> faces.isNotEmpty() && faces.none { toolOf(it.body) != null } }

/**
 * Pushes or pulls [faces] along their normals as a new face move, in the element the first one's maker is in, with its
 * distance open to type, as a drag of its handle would start one: several picked move together, each along its own
 * normal by the one distance.
 */
internal fun Session.pressOrPull(faces: List<FaceKey>) {
    // A copy's face is pressed or pulled on the original where every copy follows it.
    val moved = faces.map { part.followedOriginalOf(it.face.name) ?: it.face.name }.distinct()
    val element = part.features.firstOrNull { it.id == makerOf(moved.first()) }?.element
    val (next, id) = part.pressingOrPulling(moved.first(), PRESS_DISTANCE, element, others = moved.drop(1))
    change(next)
    made(id)
}

/**
 * The flat face picked to turn and the line it turns about, where the picks name both: two flat faces that meet along a
 * straight edge, the second turned about it; a flat face and a straight edge; or a flat face and a round face's axis.
 */
internal fun Session.turnPicked(): Pair<FaceKey, TurnAxis>? {
    val picks = view.selection.picks
    if (picks.vertices.isNotEmpty() || picks.faces.any { toolOf(it.body) != null }) return null
    val (faces, edges) = picks.faces to picks.edges
    return when {
        faces.size == 2 && edges.isEmpty() -> faces.let { (first, second) -> turnOfFaces(first, second) }
        faces.size == 1 && edges.size == 1 && flat(faces.single()) && edges.single().edge.curve is Line ->
            edges.single().faces.map { FaceReference(it.value) }.sortedBy { it.value }.takeIf { it.size == 2 }
                ?.let { (first, second) -> faces.single() to TurnAxis.Edge(EdgeReference(first, second)) }
        else -> null
    }
}

/** Of two picked faces, the flat one to turn and what it turns about: the edge they share, or the other's axis. */
private fun turnOfFaces(first: FaceKey, second: FaceKey): Pair<FaceKey, TurnAxis>? = when {
    hingeOf(first, second) != null -> second to TurnAxis.Edge(EdgeReference(referenceOf(second), referenceOf(first)))
    flat(second) && round(first) -> second to TurnAxis.OfFace(referenceOf(first))
    flat(first) && round(second) -> first to TurnAxis.OfFace(referenceOf(second))
    else -> null
}

private fun flat(face: FaceKey) = face.face.surface is Plane

private fun round(face: FaceKey) = face.face.surface is Cylinder || face.face.surface is Cone

/** Turns [face] about [axis], as a new turn with its angle open to type. */
internal fun Session.turnFace(face: FaceKey, axis: TurnAxis) = add(TURN_BASE, FaceTurnFeature(referenceOf(face), axis, TURN_ANGLE))

private fun referenceOf(face: FaceKey) = FaceReference(face.face.name.value)

// What a face is pressed or pulled, or turned, by when the action makes the move, before a value is typed.
private const val PRESS_DISTANCE = "5 mm"
private const val TURN_ANGLE = "10 deg"
