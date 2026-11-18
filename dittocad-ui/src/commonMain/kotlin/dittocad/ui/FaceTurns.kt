package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.model.document.Document
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceRotation
import dittocad.model.document.RotationAxis
import dittocad.model.document.rotatingFace
import dittocad.model.document.rotationHolderOf
import dittocad.model.document.rotationsOf
import dittocad.model.evaluation.levelFor

/**
 * The document as the drag began, flat [target] face rotated by [expression], an angle more, about the axis of its own
 * its ring stands on. A face's rotation is an attribute of the element it belongs to, never an element: it is written
 * into what made the face, or, for a face split after that, into the extension or cut of the face. Rotating about the
 * same axis as its last rotation sets that one; about another, adds one. A rotation back to nothing leaves none.
 */
internal fun Session.faceSpun(target: Target.FaceSpin, expression: String): Document {
    val values = evaluation.parameters.inScope
    val turn = quantityOf(expression, values, Dimension.ANGLE)?.value ?: return gestureFrom
    val start = gestureFrom
    val held = start.partsById[active] ?: return start
    val about = target.axis ?: RotationAxis.OwnAxis(target.face, target.which)
    val last = held.rotationHolderOf(target.face, about)?.rotationsOf(target.face)?.lastOrNull()?.takeIf { it.about == about }
    val from = last?.let { quantityOf(it.angle, values, Dimension.ANGLE)?.value } ?: 0.0
    val rotation = FaceRotation(target.face, about, Units.written.angle(from + turn))
    val level = held.levelFor(FaceMoveFeature(target.face, "0 mm"), view.editing, evaluation)
    return start.updatingPart(active) { held.rotatingFace(rotation, level) }
}
