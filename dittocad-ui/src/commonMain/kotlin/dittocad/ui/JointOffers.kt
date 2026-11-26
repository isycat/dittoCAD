package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import dittocad.viewport.FaceKey

/**
 * After a part is let go, the joint its drag took it onto, [snapped], offered, not made; none where the drag snapped to
 * nothing. The drag looks for that joint at each step, among the faces of the parts near it alone ([Snapping]), and
 * places the part so it holds: letting go searches nothing again (owner, 2026-11-26: a second search on letting go,
 * every face of the part against every face drawn, froze the window 6 to 11.8 s on the RC buggy, and could offer a
 * joint the drag had found would not hold).
 */
internal fun Session.offerJoint(snapped: Joint?) {
    if (view.inPart || snapped == null) return
    view.jointOffer = inferredOnAxis(snapped.copy(name = freeName(JOINT, document.joints.map { it.name })))
}

/**
 * The joint faces [a] and [b] of two parts suggest, offered, not made: what two parts picked by their faces may be
 * joined by (owner report 625), as two faces picked would be ([join]).
 */
internal fun Session.offerJointOf(a: FaceKey, b: FaceKey) {
    if (view.inPart) return
    val (one, other) = partFaceOf(a) to partFaceOf(b)
    if (one.part == other.part) return
    view.jointOffer = inferredOnAxis(Joint(freeName(JOINT, document.joints.map { it.name }), one, other, kindOf(listOf(a, b))))
}

/** Makes the joint offered, placing the parts so it holds, or says why it cannot. */
internal fun Session.acceptJointOffer() {
    val offer = view.jointOffer ?: return
    view.jointOffer = null
    setJoints(document.joints + inferredOnAxis(offer), document.joints.size)?.let(::refuse)
}

/** The two parts picked whole while the document is looked at whole, as rows: what a joint at their origins holds. */
internal fun Session.partsToJoin(): Pair<PartId, PartId>? {
    if (view.inPart) return null
    val parts = (view.selection as? Selection.Rows)?.rows?.map { (it as? Selection.Part)?.id ?: return null } ?: return null
    return parts.takeIf { it.size == 2 && it[0] != it[1] }?.let { it[0] to it[1] }
}

private const val JOINT = "Joint"

/** How two [faces] are held as their shapes suggest: flat mated, round on one axis, balls at one centre, else parallel. */
internal fun kindOf(faces: List<FaceKey>): JointKind = when {
    faces.all { it.face.surface is Plane } -> JointKind.MATE
    faces.all { it.face.surface is Cylinder } -> JointKind.CONCENTRIC
    faces.all { it.face.surface is Sphere } -> JointKind.BALL
    faces.any { it.face.surface is Plane } && faces.any { it.face.surface is Cylinder } -> JointKind.TANGENT
    else -> JointKind.PARALLEL
}

/** The parts [selection] picks whole, one or several; null where it picks anything else. */
internal fun partsIn(selection: Selection): List<PartId>? = when (selection) {
    is Selection.Part -> listOf(selection.id)
    is Selection.Rows -> selection.rows.map { (it as? Selection.Part)?.id ?: return null }
    else -> null
}

/**
 * The two faces of two parts a joint would join, the document looked at whole: two faces picked, or the faces two parts
 * picked whole were picked by (owner report 625: picking parts by their faces keeps them parts, and loses no joint).
 */
internal fun Session.facesPickedToJoin(): Pair<FaceKey, FaceKey>? {
    if (view.inPart) return null
    val faces = when (val picked = view.selection) {
        is Selection.Faces -> picked.faces
        else -> partsIn(picked)?.mapNotNull(view.wholeFacesPicked::get)?.takeIf { it.size == partsIn(picked)?.size }
    }?.takeIf { it.size == 2 } ?: return null
    return (faces[0] to faces[1]).takeIf { (a, b) -> partFaceOf(a).part != partFaceOf(b).part }
}
