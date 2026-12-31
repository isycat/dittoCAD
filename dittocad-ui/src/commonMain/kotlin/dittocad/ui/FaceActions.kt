// It places handles on the part's own faces, which are drawn where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.RotationAxis
import dittocad.model.document.rotatingFace
import dittocad.model.evaluation.followedOriginalOf
import dittocad.model.evaluation.middleOf
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAt
import dittocad.viewport.inPart
import dittocad.viewport.inPartAlong

/** The faces picked, where they are faces of the model a press or pull moves, none of a tool's; null where none are. */
internal fun Session.facesToMove(): List<FaceKey>? =
    (view.selection as? Selection.Faces)?.faces?.takeIf { faces -> faces.isNotEmpty() && faces.none { toolOf(it.body) != null } }

/**
 * Pushes or pulls [faces] along their normals as a new face move, after what made them, with its distance open to type,
 * as a drag of its handle would start one: several picked move together, each along its own normal by the one distance.
 * Applied, what made the faces moves them instead, wherever that can ([Pulling]).
 */
internal fun Session.pressOrPull(faces: List<FaceKey>) {
    // A copy's face is pressed or pulled on the original where every copy follows it.
    val moved = faces.map { part.followedOriginalOf(it.name) ?: it.name }.distinct()
    val pull = facesMoveHandle(this, faces)
    val (next, id) = part.pressingOrPulling(moved.first(), PRESS_DISTANCE, facesLevel(moved), others = moved.drop(1))
    change(next)
    view.pulling = pull?.let { (maker, handle) -> Pulling(id, maker, handle) }
    made(id)
}

/**
 * What moves the faces that face move [move], open as a tool, moves, found before it was made: their own [handle], of
 * [maker] where it is one's, as a drag of them sets it.
 */
internal class Pulling(val move: FeatureId, val maker: FeatureId?, val handle: Handle) {
    /** What moving the faces [distance] changes; null where that is nothing but face moves, an extension or a cut each. */
    fun by(distance: Double): List<Change>? =
        handle.drag(handle.length + distance)?.takeUnless { changes -> changes.all { it.number is Target.FaceMove } }
}

/**
 * The flat face picked to turn and the line it turns about, where the picks name both: two flat faces that meet along a
 * straight edge, the second turned about it; a flat face and a straight edge; or a flat face and a round face's axis.
 */
internal fun Session.turnPicked(): Pair<FaceKey, RotationAxis>? {
    val picks = view.selection.picks
    if (picks.vertices.isNotEmpty() || picks.faces.any { toolOf(it.body) != null }) return null
    val (faces, edges) = picks.faces to picks.edges
    return when {
        faces.size == 2 && edges.isEmpty() -> faces.let { (first, second) -> turnOfFaces(first, second) }
        faces.size == 1 && edges.size == 1 && flat(faces.single()) && edges.single().isAlong(Line::class) ->
            edges.single().faces.map { FaceReference(it.value) }.sortedBy { it.value }.takeIf { it.size == 2 }
                ?.let { (first, second) -> faces.single() to RotationAxis.Edge(EdgeReference(first, second)) }
        else -> null
    }
}

/** Of two picked faces, the flat one to turn and what it turns about: the edge they share, or the other's axis. */
private fun turnOfFaces(first: FaceKey, second: FaceKey): Pair<FaceKey, RotationAxis>? = when {
    hingeOf(first, second) != null -> second to RotationAxis.Edge(EdgeReference(referenceOf(second), referenceOf(first)))
    flat(second) && round(first) -> second to RotationAxis.OfFace(referenceOf(first))
    flat(first) && round(second) -> first to RotationAxis.OfFace(referenceOf(second))
    else -> null
}

private fun flat(face: FaceKey) = face.isOn(Plane::class)

private fun round(face: FaceKey) = face.isOn(Cylinder::class) || face.isOn(Cone::class)

/**
 * Rotates [face] about [axis], picked for it, a rotation of the face where its rotations are held, its angle open to
 * type there.
 */
internal fun Session.turnFace(face: FaceKey, axis: RotationAxis) {
    val rotation = FaceRotation(referenceOf(face), axis, TURN_ANGLE)
    val next = part.rotatingFace(rotation, newFaceMoveLevel(part, rotation.face, evaluation), ::mayChange)
    change(next)
    rotationHolder(rotation.face, axis, of = next)?.let { view.select(Selection.Feature(it.id)) }
}

private fun referenceOf(face: FaceKey) = FaceReference(face.name.value)

// What a face is pressed or pulled, or turned, by when the action makes the move, before a value is typed.
private const val PRESS_DISTANCE = "5 mm"
private val TURN_ANGLE: String get() = Language.spoken.t10Deg2()

/**
 * The rings that tilt flat [face], picked alone, once Rotate is asked for it: about its own two
 * axes in its plane, through its middle, each turning it by a turn of the face, never a move of its volume. None for a
 * face that is not flat.
 */
internal fun Session.faceRingsOf(face: FaceKey): List<Handle> {
    // Drawn where the face is; what the turn is written with, in the part's own frame.
    val plane = face.plane ?: return emptyList()
    if (face.face.edges.isEmpty()) return emptyList()
    val middle = face.drawnAt(middleOf(face.face))
    val reference = referenceOf(face)
    val (origin, normal) = face.inPart(plane.frame.origin) to face.inPartAlong(plane.frame.z)
    // About the axis picked for it, one ring, round the point of the axis nearest the face's middle.
    view.faceAxis?.let { axis -> return listOfNotNull(ringAbout(axis, face, middle, origin to normal)) }
    return listOf(plane.frame.x, plane.frame.y).mapIndexed { axis, direction ->
        val about = Line(middle, direction.normalized())
        Handle(
            HandleName.TURN[axis],
            middle,
            about.direction,
            0.0,
            Moves.Numbers(
                listOf(
                    Term(
                        Target.FaceSpin(
                            reference,
                            Line(face.inPart(middle), face.inPartAlong(about.direction)),
                            origin,
                            normal,
                            face.body,
                            axis,
                        ),
                        0.0,
                        RADIANS_PER_DEGREE,
                        writing = ::startingAngle,
                    ),
                ),
            ),
            free = true,
            gizmoAxis = axis,
            says = { startingAngle(it * RADIANS_PER_DEGREE) },
            ring = true,
        )
    }
}

/** The ring that turns [face] about [axis], round the point of it nearest [middle]; null where [axis] is not there. */
private fun Session.ringAbout(axis: RotationAxis, face: FaceKey, middle: Vec3, plane: Pair<Vec3, Vec3>): Handle? {
    val line = axisLine(axis) ?: return null
    val centre = line.origin + line.direction * ((middle - line.origin) dot line.direction)
    val spin = Target.FaceSpin(
        referenceOf(face),
        Line(face.inPart(line.origin), face.inPartAlong(line.direction)),
        plane.first,
        plane.second,
        face.body,
        axis = axis,
    )
    return Handle(
        HandleName.TURN_ABOUT_LINE,
        centre,
        line.direction,
        0.0,
        Moves.Numbers(listOf(Term(spin, 0.0, RADIANS_PER_DEGREE, writing = ::startingAngle))),
        free = true,
        // A ring about a line picked, none of the model's axes, as the move tool's about a line is.
        gizmoAxis = ALONG_ITS_NORMAL,
        says = { startingAngle(it * RADIANS_PER_DEGREE) },
        ring = true,
    )
}

/** Whether Rotate turns a face: one flat face picked alone, of no tool, outside a sketch and any tool. */
internal fun Session.faceToTurn(): FaceKey? = (view.selection as? Selection.Faces)?.faces?.singleOrNull()
    ?.takeIf { it.isOn(Plane::class) && toolOf(it.body) == null && view.tool == null && !inTool && view.sketch.feature == null }
