package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Part
import dittocad.model.document.RotationAxis
import dittocad.model.document.locatingFace
import dittocad.model.document.locationHolderOf
import dittocad.model.document.locationOf
import dittocad.model.document.rotatingFace
import dittocad.model.document.rotationHolderOf
import dittocad.model.document.rotationsOf
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.middleOf

/*
 * A face's own place, as a move sets it (Model: attributes): its location, carried whole, and its rotation about a line,
 * attributes of the element the face belongs to, held where its rotations are, by what made it or by the extension or
 * cut of it alone; never an element of its own.
 */

/** [mover]'s face as the part being edited has it now, on its own body where it names one; null where it is not there. */
internal fun Session.faceOf(mover: Mover.Face): Pair<BodyId, Face>? {
    val name = FaceName(mover.face.value)
    return evaluation.bodies.entries.filter { mover.body == null || it.key == mover.body }.firstNotNullOfOrNull { (id, body) ->
        body.faces.firstOrNull { it.name == name || name in it.origins }?.let { id to it }
    }
}

/** The element [mover]'s place is read in: what holds it, or where an extension or cut made to hold it would go. */
private fun Session.scopeOf(part: Part, mover: Mover.Face): ElementId? =
    part.locationHolderOf(mover.face, mover.body)?.element ?: part.levelFor(FaceMoveFeature(mover.face, "0 mm"), view.editing, evaluation)

/** [mover]'s location in [document], in the view's coordinates. */
internal fun Session.faceLocationIn(document: Document, mover: Mover.Face): Vec3 {
    val part = document.partsById[active] ?: return Vec3.ZERO
    val values = evaluation.parameters.inScope
    val written = part.locationHolderOf(mover.face, mover.body)?.locationOf(mover.face)?.location ?: return Vec3.ZERO
    return Locating.frameOf(part, scopeOf(part, mover), values).direction(Locating.vectorOf(written, Dimension.LENGTH, values))
}

/** Where [mover] stands in [document] from where it stands now, as the part is made: carried by its location's change. */
internal fun Session.facePlaceOf(mover: Mover.Face, document: Document): Transform =
    Transform.translation(faceLocationIn(document, mover) - faceLocationIn(this.document, mover))

/**
 * [mover]'s origin: the middle of its face as it is made now, in the view's coordinates; a round face's on its axis, so
 * it goes where the face goes however its edges are split.
 */
internal fun Session.faceOriginOf(mover: Mover.Face): Vec3 {
    val face = faceOf(mover)?.second ?: return Vec3.ZERO
    val middle = middleOf(face)
    val axis = (face.surface as? Cylinder)?.frame ?: return middle
    return axis.origin + axis.z * ((middle - axis.origin) dot axis.z)
}

/** [document] with [mover]'s face carried by [by], in the view's coordinates: its location set so. */
internal fun Session.faceMoved(document: Document, mover: Mover.Face, by: Vec3): Document {
    val part = document.partsById[active] ?: return document
    val values = evaluation.parameters.inScope
    val scope = scopeOf(part, mover)
    val now = faceLocationIn(document, mover) + by
    val own = Locating.frameOf(part, scope, values).inverse().direction(now)
    val location = FaceLocation(mover.face, Locating.lengthsWritten(own), mover.body)
    return document.updatingPart(active) { it.locatingFace(location, scope) }
}

/**
 * [document] with [mover]'s face rotated about [about], a line in the view's coordinates, by [angle] radians more than in
 * [document]: one rotation about that line, set to the whole turn.
 */
internal fun Session.faceTurned(document: Document, mover: Mover.Face, about: Line, angle: Double): Document {
    val part = document.partsById[active] ?: return document
    val values = evaluation.parameters.inScope
    val scope = scopeOf(part, mover)
    val own = Locating.frameOf(part, scope, values).inverse()
    val origin = own.point(about.origin)
    val direction = own.direction(about.direction).normalized()
    val axis = RotationAxis.Fixed(listOf(origin.x, origin.y, origin.z), listOf(direction.x, direction.y, direction.z))
    val last = part.rotationHolderOf(mover.face, axis, mover.body)?.rotationsOf(mover.face)?.lastOrNull()?.takeIf { it.about == axis }
    val from = last?.let { quantityOf(it.angle, values, Dimension.ANGLE)?.value } ?: 0.0
    val rotation = FaceRotation(mover.face, axis, Units.written.angle(from + angle), mover.body)
    return document.updatingPart(active) { it.rotatingFace(rotation, scope) }
}

/** The face of [mover], as a list names it. */
internal fun Session.faceMoverName(mover: Mover.Face): String = dittocad.model.evaluation.Names.ofFace(part, mover.face.value, evaluation)

/** The one face picked, of the model, not a tool's, where no tool is open: Move carries it in the move tool. */
internal fun Session.faceToMove(): Mover.Face? {
    val face = (view.selection as? Selection.Faces)?.faces?.singleOrNull() ?: return null
    val busy = view.tool != null || inTool || view.sketch.feature != null
    if (busy || toolOf(face.body) != null) return null
    val body = BodyId(face.body).takeIf { it in evaluation.bodies } ?: return null
    return Mover.Face(FaceReference(face.face.name.value), body.takeIf { it in evaluation.derived })
}

/** Opens the move tool on the one face picked, showing [handle]: its arrows carry the face, its rings rotate it about the pivot. */
internal fun Session.openFaceMove(handle: ToolHandle) {
    val face = faceToMove() ?: return
    toolEdit.open()
    view.tool = MoveTool(listOf(face), handle, picked = view.selection)
}

/** Whether [tool] rotates what it moves: a face only where it is flat, as a round face's rotation is not made. */
internal fun Session.rotates(tool: MoveTool): Boolean =
    tool.movers.none { mover -> mover is Mover.Face && faceOf(mover)?.second?.surface !is dittocad.kernel.geometry.Plane }
