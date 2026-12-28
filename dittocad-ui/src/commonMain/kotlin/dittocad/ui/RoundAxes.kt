// It reads round faces and their axes where their solids stand, where the features it writes name them ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionPick
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.holding
import dittocad.model.document.rotationsHeld
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.linkTo
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.partAlong
import kotlin.math.abs

/**
 * A round thing's axis wherever an axis is asked (docs/ux-standards.md §1): the line along the axis of the one round
 * face picked, a cylinder or a cone (a hole, a boss), linked to it so it follows edits until unlinked; null where one round
 * face of a volume is not all that is picked.
 */
internal fun Session.lineFromRoundFace(): ConstructionPick? = (view.selection as? Selection.Faces)?.faces?.singleOrNull()?.let(::axisLine)

/**
 * The line along the axis of the one circle or arc edge picked: that of the round face it bounds that shares its axis,
 * linked to that face; null where there is none, or a circle edge is not all that is picked.
 */
internal fun Session.lineFromCircle(): ConstructionPick? {
    val edge = (view.selection as? Selection.Edges)?.edges?.singleOrNull() ?: return null
    val circle = edge.edge.curve as? Circle ?: return null
    return roundFacesBy(edge).firstOrNull { round -> onAxisOf(round.face, circle) }?.let(::axisLine)
}

/**
 * A circular pattern, a revolve or a face turn, [feature], repeated or turned round the axis of [face], picked for it, which it follows as edits move it; it
 * says so as an inferred action. A face that is not round, or is a tool volume's, changes nothing.
 */
internal fun Session.roundFacePicked(feature: FeatureId, face: FaceKey) {
    if (toolOf(face.body) != null) return
    if (!isRound(face.face)) return patternAlong(feature, face)
    val changed = when (val definition = part.featureOrNull(feature)?.definition) {
        is PatternFeature -> definition.around(face)
        is RevolveFeature -> definition.copy(axis = RevolveAxis.About(RotationAxis.OfFace(FaceReference(face.name.value))))
        else -> part.featureOrNull(feature)?.takeIf { it.rotationsHeld.isNotEmpty() }?.let { holder ->
            val rotations = holder.rotationsHeld
            val about = RotationAxis.OfFace(FaceReference(face.name.value))
            update(feature) { it.holding(rotations.dropLast(1) + rotations.last().copy(about = about)) }
            view.announce(AXIS_FROM_ROUND)
            return
        } ?: return
    }
    update(feature) { it.copy(definition = changed) }
    view.announce(AXIS_FROM_ROUND)
}

/**
 * The axis of the round face [edge], a circle or an arc, bounds that shares its axis, as a turn about it, linked to that
 * face; null for a straight edge or one bounding no such face.
 */
internal fun Session.roundAxisOf(edge: EdgeKey): RotationAxis? {
    val circle = edge.edge.curve as? Circle ?: return null
    val round = roundFacesBy(edge).firstOrNull { onAxisOf(it.face, circle) && toolOf(it.body) == null } ?: return null
    return RotationAxis.OfFace(FaceReference(round.name.value))
}

/**
 * Sets pattern [feature] to repeat along the model's axis flat [face] is square to ([alongFace]); a face square to no
 * axis, a pattern set to repeat round, or any other feature, changes nothing.
 */
private fun Session.patternAlong(feature: FeatureId, face: FaceKey) {
    val pattern = part.featureOrNull(feature)?.definition as? PatternFeature ?: return
    val changed = alongFace(pattern, face) ?: return
    update(feature) { it.copy(definition = changed) }
}

/**
 * [pattern] repeating along the model's axis flat [face] is square to, the way it faces, its copies half as far again
 * apart as what it repeats is wide that way; null for a face square to no axis, or a pattern set to repeat round, which
 * waits for its axis, and a flat face is none.
 */
private fun Session.alongFace(pattern: PatternFeature, face: FaceKey): PatternFeature? {
    if (pattern.placement !is Placement.Along) return null
    val normal =
        (face.face.surface as? Plane)?.let { plane -> face.partAlong(if (face.forward) plane.frame.z else -plane.frame.z) } ?: return null
    val axis = Axis.entries.firstOrNull { abs(abs(normal.along(it)) - 1.0) <= SQUARE } ?: return null
    val bounds = volumesOf(Repeated(pattern.source, pattern.body)).map { it.bounds }.reduceOrNull(Aabb::union) ?: return null
    val spacing = spacingOf(bounds, axis) * (if (normal.along(axis) < 0) -1 else 1)
    return pattern.copy(placement = Placement.Along(axis, "$spacing mm"))
}

// [this] pattern repeating round the axis of round [face], following it.
private fun PatternFeature.around(face: FaceKey): PatternFeature = copy(
    placement = (placement as? Placement.Around ?: Placement.Around()).copy(
        about = RotationAxis.OfFace(FaceReference(face.name.value)),
    ),
)

/**
 * [definition], a mirror or a pattern, placed by [pick] as a click on it places one waiting for it: a construction
 * plane or a flat face is the plane a mirror reflects in; a construction line, a straight edge, a round face's axis or the
 * axis a flat face is square to is the line a pattern repeats along or round. Null where [pick] gives it nothing.
 */
internal fun Session.placedBy(definition: FeatureDefinition, pick: Pick): FeatureDefinition? = when (pick) {
    is Pick.OnDatum -> datumGives(definition, pick.feature)
    is Pick.OnEdge -> (definition as? PatternFeature)?.let { edgeGives(it, pick.key) }
    is Pick.OnFace -> faceGives(definition, pick.key)
    is Pick.OnVertex -> null
}

// [definition] placed by [face] of a volume, as [placedBy] says; null for a tool volume's face, or one that gives it nothing.
private fun Session.faceGives(definition: FeatureDefinition, face: FaceKey): FeatureDefinition? = when {
    toolOf(face.body) != null -> null
    definition is PatternFeature -> if (isRound(face.face)) definition.around(face) else alongFace(definition, face)
    definition is MirrorFeature && face.isOn(Plane::class) ->
        definition.copy(plane = PlaneReference.Face(linkTo(BodyId(face.body), face.name)))
    else -> null
}

private fun Vec3.along(axis: Axis): Double = when (axis) {
    Axis.X -> x
    Axis.Y -> y
    Axis.Z -> z
}

/**
 * Sets [feature], waiting for a click, to what construction geometry [datum] gives it: a mirror, a cut by a plane or a
 * draft the plane to reflect in, cut with or draft about, a pattern the line to repeat along; anything else changes nothing.
 */
internal fun Session.datumPicked(feature: FeatureId, datum: FeatureId) {
    val changed = part.featureOrNull(feature)?.definition?.let { datumGives(it, datum) } ?: return
    update(feature) { it.copy(definition = changed) }
}

// [definition] with what construction geometry [datum] gives it, as [datumPicked] says; null where it gives nothing.
private fun Session.datumGives(definition: FeatureDefinition, datum: FeatureId): FeatureDefinition? {
    val geometry = evaluation.datums[datum]
    return when {
        geometry is DatumGeometry.Plane -> definition.planeSetter()?.invoke(PlaneReference.Construction(datum))
        definition is PatternFeature && geometry is DatumGeometry.Line -> patternedAlong(definition, RotationAxis.Construction(datum))
        else -> null
    }
}

internal fun FeatureDefinition.planeSetter(): ((PlaneReference) -> FeatureDefinition)? = when (this) {
    is MirrorFeature -> { plane -> copy(plane = plane) }
    is PlaneCutFeature -> { plane -> copy(plane = plane) }
    is DraftFeature -> { plane -> copy(plane = plane) }
    else -> null
}

/**
 * Sets face rotation [index] of [feature] to turn about what was clicked, [pick] with [face] under it: a straight edge,
 * named by the faces it runs between; a circular edge or a round face, by the round face's axis; or a construction line.
 * Anything else, or a tool volume's, changes nothing. The axis is a reference picked on the model, never chosen from a
 * list (docs/terminology.md, face rotation).
 */
internal fun Session.axisPicked(feature: FeatureId, index: Int, pick: Pick?, face: FaceKey?) {
    val holder = part.featureOrNull(feature) ?: return
    if (index !in holder.rotationsHeld.indices) return
    val about = when (pick) {
        is Pick.OnDatum -> RotationAxis.Construction(pick.feature).takeIf { evaluation.datums[pick.feature] is DatumGeometry.Line }
        is Pick.OnEdge -> pick.key.takeIf { toolOf(it.body) == null }?.let { edge ->
            if (edge.isAlong(Line::class)) edgeReferenceOf(edge)?.let(RotationAxis::Edge) else roundAxisOf(edge)
        }
        else -> face?.takeIf { isRound(it.face) && toolOf(it.body) == null }?.let { RotationAxis.OfFace(FaceReference(it.name.value)) }
    } ?: return
    update(feature) { it.holding(it.rotationsHeld.mapIndexed { at, old -> if (at == index) old.copy(about = about) else old }) }
    view.pickingFace = null
}

/** Sets pattern [feature], waiting for a click, to repeat along the straight edge [edge]; any other edge changes nothing. */
internal fun Session.edgePicked(feature: FeatureId, edge: EdgeKey) {
    val pattern = part.featureOrNull(feature)?.definition as? PatternFeature ?: return
    val changed = edgeGives(pattern, edge) ?: return
    update(feature) { it.copy(definition = changed) }
}

// [pattern] repeating along straight [edge], between two faces of a volume; null for any other edge.
private fun Session.edgeGives(pattern: PatternFeature, edge: EdgeKey): PatternFeature? {
    if (!edge.isAlong(Line::class) || toolOf(edge.body) != null || edge.faces.size != 2) return null
    val (first, second) = edge.faces.map { FaceReference(it.value) }.sortedBy { it.value }
    return patternedAlong(pattern, RotationAxis.Edge(EdgeReference(first, second)))
}

// [pattern] repeating along the line [along] names, its copies spaced to stand apart that way.
private fun Session.patternedAlong(pattern: PatternFeature, along: RotationAxis): PatternFeature? =
    alongLine(Repeated(pattern.source, pattern.body), along)?.let { pattern.copy(placement = it) }

// How near a face's normal must lie to an axis for the face to be square to it.
private const val SQUARE = 1e-9

/** What a pattern's axis taken from a round face is announced as. */
val AXIS_FROM_ROUND: String get() = Language.spoken.axisFromCylinder()

// The line on [round]'s axis, linked to it, where it is a round face of a volume.
private fun axisLine(round: FaceKey): ConstructionPick? = round.takeIf { isRound(it.face) && toolOf(it.body) == null }?.let {
    ConstructionPick.OnAxis(linkTo(BodyId(it.body), it.name))
}

// The faces [edge] bounds, as picked faces of its body.
private fun Session.roundFacesBy(edge: EdgeKey): List<FaceKey> = edge.faces.mapNotNull { name ->
    view.shown.keyNamed(edge.body, name)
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
