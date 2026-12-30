// It places handles on the part's own faces, which are drawn where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Problem
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnAt
import dittocad.viewport.standingAlong
import dittocad.viewport.standingAt
import kotlin.math.sign

/**
 * The size typed to move a picked face that nothing sizes yet, as its press-pull handle moves it (regression case 629): a
 * round face's radius, drawn as its own size is and typed there, which the handle's tap opens too; any other face's
 * distance to move, opened by the tap. [shown] is what [handlesShown] gives now, found once by the caller.
 */
internal fun faceMoveSize(session: Session, shown: Pair<FeatureId?, List<Handle>>?): Pair<DrivenSize, (String) -> Unit>? {
    val face = (session.view.selection as? Selection.Faces)?.faces?.singleOrNull() ?: return null
    val (feature, handles) = shown ?: return null
    // A face moved already is moved on by the distance of its press-pull, whose own size that handle's tap opens.
    val moved = feature?.let { session.definitionOf(it) } is FaceMoveFeature
    val handle = handles.singleOrNull { it.name == HandleName.FACE_MOVE || (moved && it.name == HandleName.DISTANCE) } ?: return null
    val set = { length: Double ->
        val reach = handle.reach
        val changes = handle.drag(length)?.takeIf { reach == null || length in reach }
        if (changes == null) {
            session.refuse(
                Problem(
                    Language.spoken.theFaceCannotMoveFromWhere(startingSize(length - handle.length)),
                    at = listOf(handle.at),
                    remedy = reachableFrom(handle, length),
                ),
            )
        } else {
            session.dragTo(feature, changes)
        }
    }
    val parameters = session.evaluation.parameters.inScope
    return radiusMove(face, handle, parameters, set) ?: distanceMove(handle, session.view.editingSize, parameters, set)
}

/**
 * The size of the handle tapped, [shown] among the handles, where none of the [sizes] drawn is it, as the height of a
 * code volume's box on its top face: its length, typed where the handle stands, sets the handle to
 * it, as dragging it there would. Null with no handle tapped, or one whose size is drawn already.
 */
internal fun tappedSize(
    session: Session,
    shown: Pair<FeatureId?, List<Handle>>?,
    sizes: List<DrivenSize>,
): Pair<DrivenSize, (String) -> Unit>? {
    val editing = session.view.editingSize ?: return null
    if (sizes.any { it.key == editing }) return null
    val (feature, handles) = shown ?: return null
    val handle = handles.singleOrNull { it.drags && tapKeyOf(it) == editing } ?: return null
    // Written and read as the handle's own kind of number: a ring's an angle, never a length (owner, 2026-11-24).
    val shown = handle.says?.invoke(handle.length) ?: Units.onModel.length(handle.length)
    val size = DrivenSize(
        sizeLabelOf(handle),
        handle.written(handle.length),
        Annotation.Note(handle.at, shown, fixed = true),
        key = editing,
        dimension = handle.dimension,
    )
    val parameters = session.evaluation.parameters.inScope
    return size to { expression ->
        handle.numberOf(expression, parameters)?.let { length ->
            val changes = handle.drag(length)?.takeIf { handle.reach == null || length in checkNotNull(handle.reach) }
            if (changes == null) {
                session.refuse(
                    Problem(
                        Language.spoken.cannotBe(handle.name, handle.written(length)),
                        at = listOf(handle.at),
                        remedy = reachableFrom(handle, length),
                    ),
                )
            } else {
                session.dragTo(feature, changes)
            }
        }
    }
}

/** The distance a new press-pull of a flat face moves it, opened by a tap on its handle, [editing] it. */
private fun distanceMove(
    handle: Handle,
    editing: String?,
    parameters: Map<String, Quantity>,
    set: (Double) -> Unit,
): Pair<DrivenSize, (String) -> Unit>? {
    if (handle.name != HandleName.FACE_MOVE || editing != HandleName.FACE_MOVE) return null
    val size = DrivenSize(
        HandleName.FACE_MOVE,
        startingSize(0.0),
        Annotation.Note(handle.at, Units.onModel.length(0.0), fixed = true),
        measured = true,
        key = HandleName.FACE_MOVE,
    )
    return size to { expression -> lengthOf(expression, parameters)?.let { set(handle.length + it) } }
}

/** A round face's radius, which typed moves the face out from its axis or in toward it by as much as the radius changes. */
private fun radiusMove(
    face: FaceKey,
    handle: Handle,
    parameters: Map<String, Quantity>,
    set: (Double) -> Unit,
): Pair<DrivenSize, (String) -> Unit>? {
    val cylinder = face.face.surface as? Cylinder ?: return null
    // Worked out where the face's solid stands, the handle carried there from where it is drawn, and drawn back.
    val axis = cylinder.frame
    val at = face.standingAt(handle.at)
    val centre = axis.origin + axis.z * ((at - axis.origin) dot axis.z)
    // The face's outside is away from its axis on a post, toward it in a hole: a bigger radius moves one out, the other in.
    val outward = sign((at - centre) dot face.standingAlong(handle.direction)).takeIf { it != 0.0 } ?: return null
    val size = DrivenSize(
        SizeField.RADIUS.label,
        startingSize(cylinder.radius),
        Annotation.Radius(face.drawnAt(centre), handle.at, "R ${Units.onModel.length(cylinder.radius)}"),
        measured = true,
        key = if (handle.name == HandleName.FACE_MOVE) HandleName.FACE_MOVE else FACE_RADIUS,
    )
    return size to { expression ->
        lengthOf(expression, parameters)?.let { radius -> set(handle.length + (radius - cylinder.radius) * outward) }
    }
}

/**
 * The sizes shown on the model with what setting each does, those a tapped handle opens for typing among them: what
 * the viewport draws and edits as [aim] sees the model, a label past a handle's tip [labelPixels] beyond it.
 */
internal fun typableSizes(
    session: Session,
    aim: Aim,
    over: (Vec3) -> Over,
    labelPixels: Float,
): Pair<List<DrivenSize>, (DrivenSize, String) -> Unit> =
    session.sizesKept.found.at(SizeView(aim.camera, aim.size, aim::visible, over, labelPixels)).let { it.driven to it.set }

/** What a size at a point would be drawn over: the picked faces count as most in the way, then the rest of their bodies. */
internal fun overOf(session: Session, aim: Aim): (Vec3) -> Over {
    // Worked out once for each selection and scene, not each frame the view turns (regression case 628).
    val (picked, bodies) = session.view.highlighted.setsOf(highlightedFaces(session, session.view.selection))
    return { point ->
        val drawn = aim.drawnAt(point)
        when {
            drawn == null -> Over.AIR
            drawn in picked -> Over.PICKED
            drawn.body in bodies -> Over.SAME_BODY
            else -> Over.OTHER_BODY
        }
    }
}

/** What a tap on [handle] opens for typing: its size's label, told apart from another picked face's of that label. */
internal fun tapKeyOf(handle: Handle): String = handle.of?.let { "${sizeLabelOf(handle)} $it" } ?: sizeLabelOf(handle)

// The key of a moved round face's radius, apart from the distance of the press-pull that moved it.
internal val FACE_RADIUS: String get() = Language.spoken.faceRadius()

// What a size refused for being out of reach offers to try.
internal val REACHABLE: String get() = Language.spoken.typeASizeItCanReach()

/**
 * What to type where [length] lies past where [handle] can go: the furthest it moves that way from where it stands, said
 * as a distance to move, where that is known; never the length changed to it unasked.
 */
internal fun reachableFrom(handle: Handle, length: Double): String {
    val reach = handle.reach ?: return REACHABLE
    val end = if (length > reach.endInclusive) reach.endInclusive else reach.start
    return if (end.isFinite()) Language.spoken.moveItAtMost(startingSize(end - handle.length)) else REACHABLE
}
