package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import dittocad.viewport.FaceKey
import kotlin.math.abs

/**
 * After part [part] is let go, the joint its faces suggest with another part's, as drawn: [snapped], the joint the drag
 * took it onto, where it was; else a flat face lying against another, facing it, where they overlap, or a round face on
 * another's axis. The nearest is offered, not made.
 */
internal fun Session.offerJoint(part: PartId, snapped: Joint? = null) {
    if (view.inPart) return
    snapped?.let {
        view.jointOffer = inferredOnAxis(it.copy(name = freeName(JOINT, document.joints.map { joint -> joint.name })))
        return
    }
    val faces = view.shown.faces.filterNot { it.body.startsWith(CLASH) }
    val (mine, theirs) = faces.partition { view.drawing.partOf(it.body) == part }
    val joined = document.joints.flatMap { listOf(it.a, it.b) }.toSet()
    val best = mine.flatMap { one -> theirs.mapNotNull { other -> fit(other, one)?.let { Triple(other, one, it) } } }
        .filter { (other, one) -> partFaceOf(other) !in joined || partFaceOf(one) !in joined }
        .minByOrNull { it.third.second }
        ?: return
    val (other, one, fit) = best
    view.jointOffer = inferredOnAxis(Joint(freeName(JOINT, document.joints.map { it.name }), partFaceOf(other), partFaceOf(one), fit.first))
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

/** How [a] and [b] could be joined where they are, and how far they are from it; null where they are not near. */
private fun fit(a: FaceKey, b: FaceKey): Pair<JointKind, Double>? {
    val (one, other) = a.face.surface to b.face.surface
    return when {
        one is Plane && other is Plane -> {
            val facing = (one.frame.z dot other.frame.z) * (if (a.face.forward == b.face.forward) 1.0 else -1.0)
            val gap = abs(one.signedDistance(faceMiddle(b)))
            val across = (faceMiddle(b) - faceMiddle(a)).let { it - one.frame.z * (it dot one.frame.z) }.length
            (JointKind.MATE to gap).takeIf { facing <= -ALIGNED && gap <= NEAR && across <= reach(a) + reach(b) }
        }
        one is Cylinder && other is Cylinder -> {
            val along = abs(one.frame.z dot other.frame.z)
            val off = (other.frame.origin - one.frame.origin).let { it - one.frame.z * (it dot one.frame.z) }.length
            (JointKind.CONCENTRIC to off).takeIf { along >= ALIGNED && off <= minOf(one.radius, other.radius) }
        }
        else -> null
    }
}

/** How far [key]'s face reaches from its middle. */
private fun reach(key: FaceKey): Double {
    val middle = faceMiddle(key)
    return key.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.maxOfOrNull { it.distanceTo(middle) } ?: 0.0
}

private const val JOINT = "Joint"

// Faces within 3 degrees of facing one way, and this near, are near enough to be offered a joint.
private val ALIGNED = kotlin.math.cos(3.0 * kotlin.math.PI / 180.0)
private const val NEAR = 2.0
