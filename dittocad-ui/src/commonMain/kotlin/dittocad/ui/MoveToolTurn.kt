package dittocad.ui

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.axisOfFace
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.lineOfEdge
import dittocad.model.evaluation.ownAxisOf

/**
 * Has the open move tool rotate about what [pick] is: a straight edge, a round face's axis or a construction line,
 * where it lies now. False, nothing changed, where it is none of them.
 */
internal fun Session.turnAbout(pick: Pick?): Boolean {
    val open = view.tool ?: return false
    val bodies = evaluation.bodies
    val about = when (pick) {
        // A circle or an arc rotates it about the axis of the round face it bounds (report 521).
        is Pick.OnEdge -> roundAxisOf(pick.key)?.also { view.announce(AXIS_FROM_ROUND) }?.let { lineOf(it) }
            ?: pick.key.takeIf { it.isAlong(Line::class) }?.faces?.map { FaceReference(it.value) }?.sortedBy { it.value }
                ?.takeIf { it.size == 2 }?.let { (first, second) -> lineOfEdge(EdgeReference(first, second), bodies.laidOutView()) }
        is Pick.OnFace -> pick.key.takeIf { it.isOn(Cylinder::class) || it.isOn(Cone::class) }
            ?.let { axisOfFace(FaceReference(it.name.value), bodies.laidOutView()) }?.also { view.announce(AXIS_FROM_ROUND) }
        is Pick.OnDatum -> (evaluation.datums[pick.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) }
        is Pick.OnVertex, null -> null
    } ?: return false
    open.about = about
    open.pivot = null
    open.handle = ToolHandle.ROTATE
    // The angle opens for typing at once: R, a line clicked, a number typed (regression case 609).
    view.editingSize = HandleName.TURN_ABOUT_LINE
    return true
}

/** Turns what the open move tool moves by [expression], an angle, about the line it rotates about, as one drag would. */
internal fun Session.turnBy(expression: String) {
    val open = view.tool ?: return
    val about = open.about ?: return
    beginGesture()
    dragTo(null, listOf(Change(Target.Spin(open.movers, about), expression)))
    endGesture()
}

/**
 * Whether a click on [pick] with the open move tool's rings shown picks the line it rotates about: an edge or a
 * construction line, with no step to ask for one first (report 609). A face or a corner picks what moves, as ever.
 */
internal fun Session.turnsAboutClicked(pick: Pick?): Boolean = (view.faceRings && faceAxisPicked(pick)) ||
    (view.tool?.handle == ToolHandle.ROTATE && (pick is Pick.OnEdge || pick is Pick.OnDatum) && turnAbout(pick))

/**
 * Has the rings of the face picked alone rotate it about what [pick] is: a straight edge, a round face's axis, or a
 * construction line, which the rotation keeps as its axis and follows. False, nothing changed, where it is none of them.
 */
private fun Session.faceAxisPicked(pick: Pick?): Boolean {
    val axis = when (pick) {
        is Pick.OnEdge -> roundAxisOf(pick.key)?.also { view.announce(AXIS_FROM_ROUND) }
            ?: pick.key.takeIf { it.isAlong(Line::class) }?.faces?.map { FaceReference(it.value) }?.sortedBy { it.value }
                ?.takeIf { it.size == 2 }?.let { (first, second) -> RotationAxis.Edge(EdgeReference(first, second)) }
        is Pick.OnFace -> pick.key.takeIf { it.isOn(Cylinder::class) || it.isOn(Cone::class) }
            ?.let { RotationAxis.OfFace(FaceReference(it.name.value)) }?.also { view.announce(AXIS_FROM_ROUND) }
        is Pick.OnDatum -> pick.feature.takeIf { evaluation.datums[it] is DatumGeometry.Line }?.let { RotationAxis.Construction(it) }
        is Pick.OnVertex, null -> null
    } ?: return false
    if (lineOf(axis) == null) return false
    view.faceAxis = axis
    return true
}

/** Where [axis] lies in the part being edited now; null where it is not there. */
internal fun Session.axisLine(axis: RotationAxis): Line? = lineOf(axis)

/** Where [about] lies in the part being edited now; null where it is not there. */
private fun Session.lineOf(about: RotationAxis): Line? = when (about) {
    is RotationAxis.Edge -> lineOfEdge(about.edge, evaluation.bodies.laidOutView())
    is RotationAxis.OfFace -> axisOfFace(about.face, evaluation.bodies.laidOutView())
    is RotationAxis.OwnAxis -> ownAxisOf(about, evaluation.bodies.laidOutView())
    is RotationAxis.Construction -> (evaluation.datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) }
    is RotationAxis.Principal, is RotationAxis.Fixed -> null
}

/** Has the open move tool's rings rotate about [point], picked as its pivot: about what moves' own axes through it. */
internal fun Session.pivotTo(point: Vec3) {
    val open = view.tool ?: return
    open.pivot = point
    open.about = null
    open.handle = ToolHandle.ROTATE
}
