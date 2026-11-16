package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.Face
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.linkTo
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.abs

/**
 * A round thing's axis wherever an axis is asked (docs/ux-standards.md §1): the line along the axis of the one round
 * face picked, a cylinder or a cone (a hole, a boss), linked to it so it follows edits until unlinked; null where one round
 * face of a volume is not all that is picked.
 */
internal fun Session.lineFromRoundFace(): Datum? = (view.selection as? Selection.Faces)?.faces?.singleOrNull()?.let(::axisLine)

/**
 * The line along the axis of the one circle or arc edge picked: that of the round face it bounds that shares its axis,
 * linked to that face; null where there is none, or a circle edge is not all that is picked.
 */
internal fun Session.lineFromCircle(): Datum? {
    val edge = (view.selection as? Selection.Edges)?.edges?.singleOrNull() ?: return null
    val circle = edge.edge.curve as? Circle ?: return null
    return roundFacesBy(edge).firstOrNull { round -> onAxisOf(round.face, circle) }?.let(::axisLine)
}

/**
 * A circular pattern, a revolve or a face turn, [feature], repeated or turned round the axis of [face], picked for it, which it follows as edits move it; it
 * says so as an inferred action. A face that is not round, or is a tool volume's, changes nothing.
 */
internal fun Session.roundFacePicked(feature: FeatureId, face: FaceKey) {
    if (!isRound(face.face) || toolOf(face.body) != null) return
    val about = TurnAxis.OfFace(FaceReference(face.face.name.value))
    val changed = when (val definition = part.featureOrNull(feature)?.definition) {
        is PatternFeature -> definition.copy(
            placement = (definition.placement as? Placement.Around ?: Placement.Around()).copy(about = about),
        )
        is RevolveFeature -> definition.copy(axis = RevolveAxis.About(about))
        is FaceTurnFeature -> definition.copy(about = about)
        else -> return
    }
    update(feature) { it.copy(definition = changed) }
    view.announce(AXIS_FROM_ROUND)
}

/**
 * The axis of the round face [edge], a circle or an arc, bounds that shares its axis, as a turn about it, linked to that
 * face; null for a straight edge or one bounding no such face.
 */
internal fun Session.roundAxisOf(edge: EdgeKey): TurnAxis? {
    val circle = edge.edge.curve as? Circle ?: return null
    val round = roundFacesBy(edge).firstOrNull { onAxisOf(it.face, circle) && toolOf(it.body) == null } ?: return null
    return TurnAxis.OfFace(FaceReference(round.face.name.value))
}

/** What a pattern's axis taken from a round face is announced as. */
const val AXIS_FROM_ROUND = "Axis from cylinder"

// The line on [round]'s axis, linked to it, where it is a round face of a volume.
private fun axisLine(round: FaceKey): Datum? = round.takeIf { isRound(it.face) && toolOf(it.body) == null }?.let {
    Datum.OnAxis(linkTo(BodyId(it.body), it.face.name))
}

// The faces [edge] bounds, as picked faces of its body.
private fun Session.roundFacesBy(edge: EdgeKey): List<FaceKey> = edge.faces.mapNotNull { name ->
    view.shown.faces.firstOrNull { it.body == edge.body && it.face.name == name }
}

private fun isRound(face: Face): Boolean = face.surface is Cylinder || face.surface is Cone

// Whether round [face]'s axis is [circle]'s: through its centre, along its normal.
private fun onAxisOf(face: Face, circle: Circle): Boolean {
    val frame = when (val surface = face.surface) {
        is Cylinder -> surface.frame
        is Cone -> surface.frame
        else -> return false
    }
    val along = frame.z.normalized()
    val offset = circle.frame.origin - frame.origin
    val off = (offset - along * (offset dot along)).length
    return off <= ON_AXIS && abs(abs(along dot circle.frame.z.normalized()) - 1) <= ON_AXIS
}

// How near, in millimetres and as a cosine, a circle's centre and normal must be to a round face's axis to share it.
private const val ON_AXIS = 1e-6
