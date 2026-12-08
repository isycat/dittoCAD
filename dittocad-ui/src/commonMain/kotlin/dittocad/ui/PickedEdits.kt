// It names a face's edges to the part's features where its solid stands ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.viewport.InPart
import kotlin.math.abs

/**
 * Drags the press-pull handle the one face picked shows [by] millimetres further, as the pointer dragging it does;
 * false where the selection shows no such handle.
 */
fun Session.dragPickedFace(by: Double): Boolean {
    val (feature, handles) = handlesShown(this) ?: return false
    val handle = handles.singleOrNull() ?: return false
    dragTo(feature, handle.drag(handle.length + by) ?: return false)
    return true
}

/**
 * The press-pull handle the one face picked shows, held as the pointer holds it from its press until [end]: each [to]
 * a step of one drag, its distance from where it was pressed; null where the selection shows no such handle.
 */
fun Session.holdPickedFace(): HeldFace? {
    val (feature, handles) = handlesShown(this) ?: return null
    val handle = handles.singleOrNull() ?: return null
    beginGesture()
    return HeldFace(this, feature, handle)
}

/** A picked face's handle held in one drag ([holdPickedFace]). */
class HeldFace internal constructor(private val session: Session, private val feature: FeatureId?, private val handle: Handle) {
    /** Drags it [by] millimetres from where it was pressed; false where the handle cannot be taken there. */
    fun to(by: Double): Boolean = handle.drag(handle.length + by)?.let { session.dragTo(feature, it) } != null

    /** Lets it go: the drag one edit. */
    fun end() = session.endGesture()
}

/** The locked parameter the press-pull handle the one face picked shows would set; null where it sets none. */
fun Session.pickedFaceLockedBy(): String? = handlesShown(this)?.second?.singleOrNull()?.locked

/**
 * Turns the one flat face picked [degrees] by ring [axis] of the two Rotate shows on it, in one drag of the ring as the
 * pointer gives it; false where no such ring shows.
 */
fun Session.turnPickedFace(axis: Int, degrees: Double): Boolean {
    val (feature, handles) = handlesShown(this) ?: return false
    val ring = handles.filter { it.ring }.getOrNull(axis) ?: return false
    val changes = ring.drag(degrees) ?: return false
    beginGesture()
    dragTo(feature, changes)
    endGesture()
    return true
}

/**
 * Chamfers [size] the first edge the one face picked shares with another face of its volume, as the chamfer command
 * does on a picked edge; its feature, or null where the selection is no face with such an edge.
 */
fun Session.chamferPickedEdge(size: String): FeatureId? {
    val face = (view.selection as? Selection.Faces)?.faces?.singleOrNull() ?: return null
    val body = view.shown.body(face.body)?.body ?: return null
    val beside = body.faces.firstOrNull { other -> other !== face.face && other.edges.any { it in face.face.edges } } ?: return null
    val edge = EdgeReference(FaceReference(face.name.value), FaceReference(beside.name.value))
    // By its own id, never by its place: one that fails as it is made is not kept (report 308), and the part's last
    // feature is then another (report 406).
    val made = add(Language.spoken.chamfer(), BlendFeature(listOf(edge), size, BlendShape.CHAMFER))
    return made.takeIf { part.featureOrNull(it)?.definition is BlendFeature }
}

/**
 * Turns what the open move tool moves [degrees] by its ring about [axis], about the pivot picked where there is one, in
 * one drag of the ring as the pointer gives it; false where no such ring shows.
 */
fun Session.turnMoveRing(axis: Vec3, degrees: Double): Boolean {
    val (feature, handles) = handlesShown(this) ?: return false
    val ring = handles.filter { it.ring }.firstOrNull { abs(it.direction.normalized() dot axis.normalized()) > 1 - ALIGNED } ?: return false
    val changes = ring.drag(degrees) ?: return false
    beginGesture()
    dragTo(feature, changes)
    endGesture()
    return true
}

/**
 * Moves what the open move tool moves [by] millimetres along its arrow along [axis], in one drag of the arrow as the
 * pointer gives it; false where no such arrow shows.
 */
fun Session.dragMoveArrow(axis: Vec3, by: Double): Boolean {
    val (feature, handles) = handlesShown(this) ?: return false
    val arrow = handles.filter { !it.ring }.firstOrNull { (it.direction.normalized() dot axis.normalized()) > 1 - ALIGNED } ?: return false
    val changes = arrow.drag(arrow.length + by) ?: return false
    beginGesture()
    dragTo(feature, changes)
    endGesture()
    return true
}

/** How near to one the share of a ring's axis along the axis asked for must be for it to be that ring. */
private const val ALIGNED = 1e-9
