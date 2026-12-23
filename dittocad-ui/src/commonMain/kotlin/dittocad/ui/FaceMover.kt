package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.Part
import dittocad.model.document.RotationAxis
import dittocad.model.document.lastRotationAbout
import dittocad.model.document.locatingFace
import dittocad.model.document.locationHolderOf
import dittocad.model.document.locationOf
import dittocad.model.document.rotatingFace
import dittocad.model.document.rotationHolderOf
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.OwnMotion
import dittocad.model.evaluation.StandingFace
import dittocad.model.evaluation.TurnedSlide
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.middleOf
import dittocad.model.evaluation.motionIn
import dittocad.model.evaluation.standingAs
import dittocad.model.evaluation.turnedSlideOf

/*
 * A face's own place, as a move sets it (Model: attributes): its location, carried whole, and its rotation about a line,
 * attributes of the element the face belongs to, held where its rotations are, by what made it or by the extension or
 * cut of it alone; never an element of its own.
 */

/**
 * [mover]'s face as the part being edited has it now, on its own body where it names one, read where that body's solid
 * stands, nothing laid out; null where it is not there.
 */
internal fun Session.faceOf(mover: Mover.Face): Pair<BodyId, StandingFace>? {
    val name = FaceName(mover.face.value)
    return madeFrom.evaluation.bodies.entries.filter { mover.body == null || it.key == mover.body }.firstNotNullOfOrNull { (id, volume) ->
        volume.solid.faceNamed(name)?.let { id to StandingFace(it, volume.standingAs(id)) }
    }
}

/** The element [mover]'s place is read in: what holds it, or where an extension or cut made to hold it would go. */
private fun Session.scopeOf(part: Part, mover: Mover.Face): ElementId? = part.locationHolderOf(mover.face, mover.body)?.element
    ?: part.levelFor(FaceMoveFeature(mover.face, "0 mm"), view.editing, madeFrom.evaluation)

/**
 * [mover]'s location in [document], in the view's coordinates: how far it moves the face's middle, which for a face its
 * holder turns as well is as far as the turned face slides ([TurnedSlide]).
 */
internal fun Session.faceLocationIn(document: Document, mover: Mover.Face): Vec3 = faceLocationOf(document.partsById[active], mover)

// [mover]'s location as [part] writes it, in the view's coordinates ([faceLocationIn]).
private fun Session.faceLocationOf(part: Part?, mover: Mover.Face): Vec3 {
    if (part == null) return Vec3.ZERO
    val values = madeFrom.evaluation.parameters.inScope
    val holder = part.locationHolderOf(mover.face, mover.body)
    val written = holder?.locationOf(mover.face)?.location ?: return Vec3.ZERO
    val location = Locating.vectorOf(written, Dimension.LENGTH, values)
    return slideOf(part, mover, holder)?.moveOf(location) ?: carryOf(part, mover, holder).carry.direction(location)
}

/** How a location moves [mover]'s face where [holder] turns it as well, as the run measures it; null where it does not. */
private fun Session.slideOf(part: Part, mover: Mover.Face, holder: Feature?): TurnedSlide? {
    val values = madeFrom.evaluation.parameters.inScope
    val scope = Locating.frameOf(part, scopeOf(part, mover), values)
    return holder?.turnedSlideOf(mover.face, mover.body, scope, madeFrom.evaluation)
}

/**
 * What carries a place written in [holder], [mover]'s face's location or a line it turns about, to the view: where the
 * scope it is read in stands, then where [holder]'s own location, rotation and reflection take what it makes, as the
 * run carries the face it moves or turns ([motionIn]): a grown holder's growth too, so a face moved as far as it is
 * dragged is moved as many times less far as the holder makes it.
 */
private fun Session.carryOf(part: Part, mover: Mover.Face, holder: Feature?): OwnMotion {
    val values = madeFrom.evaluation.parameters.inScope
    val scope = Locating.frameOf(part, scopeOf(part, mover), values)
    val own = holder?.motionIn(scope, values, madeFrom.evaluation.bodies.laidOutView(), madeFrom.evaluation.datums) ?: OwnMotion.NONE
    return own.from(scope)
}

/**
 * Where [mover] stands in [document] from where it stands as the part is made now: carried by its location's change
 * from the part that evaluation was made of. A drag's steps run ahead of their evaluations, the document moved on while
 * the face is drawn where an earlier step left it: read against the document instead, each step moved the face again by
 * all the evaluation lagged, faster the further behind it fell (owner reports 145 and 146: the Wabeco table's top flung
 * 818 mm by one drag).
 */
internal fun Session.facePlaceOf(mover: Mover.Face, document: Document): Transform {
    val made = madeFrom.part.takeIf { it.id == active } ?: this.document.partsById[active]
    return Transform.translation(faceLocationIn(document, mover) - faceLocationOf(made, mover))
}

/**
 * [mover]'s origin: the middle of its face as it is made now, in the view's coordinates; a round face's on its axis, so
 * it goes where the face goes however its edges are split.
 */
internal fun Session.faceOriginOf(mover: Mover.Face): Vec3 {
    val standing = faceOf(mover)?.second ?: return Vec3.ZERO
    val face = standing.face
    val middle = middleOf(face)
    val axis = (face.surface as? Cylinder)?.frame ?: return standing.on.point(middle)
    return standing.on.point(axis.origin + axis.z * ((middle - axis.origin) dot axis.z))
}

/** [document] with [mover]'s face carried by [by], in the view's coordinates: its location set so. */
internal fun Session.faceMoved(document: Document, mover: Mover.Face, by: Vec3): Document {
    val part = document.partsById[active] ?: return document
    val values = madeFrom.evaluation.parameters.inScope
    val scope = scopeOf(part, mover)
    val holder = part.locationHolderOf(mover.face, mover.body)
    val written = holder?.locationOf(mover.face)?.location?.let { Locating.vectorOf(it, Dimension.LENGTH, values) } ?: Vec3.ZERO
    // A face its holder turns as well goes as far as its turned face slides; else as far as its location carries it.
    val own = slideOf(part, mover, holder)?.let { slide ->
        if (by.length == 0.0) written else slide.shiftFor(by, listOf(by.normalized()))?.let { written + it }
    } ?: carryOf(part, mover, holder).back.direction(faceLocationIn(document, mover) + by)
    val location = FaceLocation(mover.face, Locating.lengthsWritten(own), mover.body)
    return document.updatingPart(active) { it.locatingFace(location, scope) }
}

/**
 * [document] with [mover]'s face rotated about [about], a line in the view's coordinates, by [angle] radians more than in
 * [document]: one rotation about that line, set to the whole turn.
 */
internal fun Session.faceTurned(document: Document, mover: Mover.Face, about: Line, angle: Double): Document {
    val part = document.partsById[active] ?: return document
    val values = madeFrom.evaluation.parameters.inScope
    val scope = scopeOf(part, mover)
    val own = carryOf(part, mover, part.rotationHolderOf(mover.face, null, mover.body)).back
    val origin = own.point(about.origin)
    val direction = own.direction(about.direction).normalized()
    val axis = RotationAxis.Fixed(listOf(origin.x, origin.y, origin.z), listOf(direction.x, direction.y, direction.z))
    val last = part.rotationHolderOf(mover.face, axis, mover.body)?.lastRotationAbout(mover.face, axis, mover.body)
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
    return Mover.Face(FaceReference(face.name.value), body.takeIf { it in evaluation.derived })
}

/** Opens the move tool on the one face picked, showing [handle]: its arrows carry the face, its rings rotate it about the pivot. */
internal fun Session.openFaceMove(handle: ToolHandle) {
    val face = faceToMove() ?: return
    toolEdit.open()
    view.tool = MoveTool(listOf(face), handle, picked = view.selection)
}

/**
 * Whether [tool] rotates what it moves: a face only where it is flat, as a round face's rotation is not made, and no
 * construction point, which turned about itself is as it was.
 */
internal fun Session.rotates(tool: MoveTool): Boolean = tool.movers.none { mover ->
    when (mover) {
        is Mover.Face -> faceOf(mover)?.second?.face?.surface !is dittocad.kernel.geometry.Plane
        is Mover.Volume -> evaluation.datums[mover.feature] is DatumGeometry.Point
        is Mover.Element, is Mover.Part -> false
    }
}
