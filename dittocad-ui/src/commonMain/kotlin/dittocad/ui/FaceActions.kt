package dittocad.ui

import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey

/** The one face picked, where it is a face of the model a press or pull moves, not of a tool's. */
internal fun Session.faceToMove(): FaceKey? =
    (view.selection as? Selection.Faces)?.faces?.singleOrNull()?.takeIf { toolOf(it.body) == null }

/**
 * Pushes or pulls [face] along its normal as a new face move, in the element its maker is in, with its distance open to
 * type, as a drag of its handle would start one.
 */
internal fun Session.pressOrPull(face: FaceKey) {
    val element = part.features.firstOrNull { it.id == makerOf(face.face.name) }?.element
    val (next, id) = part.pressingOrPulling(face.face.name, PRESS_DISTANCE, element)
    change(next)
    made(id)
}

/** The two flat faces picked, where they meet along a straight edge: the one to turn last, the one it turns about first. */
internal fun Session.facesToTurn(): Pair<FaceKey, FaceKey>? =
    (view.selection as? Selection.Faces)?.faces?.takeIf { faces -> faces.size == 2 && faces.none { toolOf(it.body) != null } }
        ?.let { (still, turned) -> (still to turned).takeIf { hingeOf(still, turned) != null } }

/** Turns [turned] about the edge it shares with [still], as a new turn with its angle open to type. */
internal fun Session.turnFace(still: FaceKey, turned: FaceKey) =
    add(TURN_BASE, FaceTurnFeature(FaceReference(turned.face.name.value), FaceReference(still.face.name.value), TURN_ANGLE))

// What a face is pressed or pulled, or turned, by when the action makes the move, before a value is typed.
private const val PRESS_DISTANCE = "5 mm"
private const val TURN_ANGLE = "10 deg"
