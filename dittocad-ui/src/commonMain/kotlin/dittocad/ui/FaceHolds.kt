package dittocad.ui

import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.HandleOwner
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import kotlin.math.abs

/** The two flat faces picked, the one to hold to first and the one held second, where neither is a tool's. */
internal fun Session.facesToHold(): Pair<FaceKey, FaceKey>? = (view.selection as? Selection.Faces)?.faces?.takeIf { faces ->
    faces.size == 2 && faces.all { it.face.surface is Plane && toolOf(it.body) == null }
}?.let { (held, moved) -> held to moved }

/** Whether two flat faces' planes are parallel, either way round. */
internal fun parallel(one: FaceKey, other: FaceKey): Boolean =
    abs(abs((one.face.surface as Plane).frame.z dot (other.face.surface as Plane).frame.z) - 1.0) <= Tolerance.DEFAULT.angular

/** The two faces picked, one of them round, the one to hold to first and the one held second, where neither is a tool's. */
internal fun Session.roundToHold(): Pair<FaceKey, FaceKey>? = (view.selection as? Selection.Faces)?.faces?.takeIf { faces ->
    faces.size == 2 && faces.any { it.face.surface is Cylinder } &&
        faces.all { (it.face.surface is Plane || it.face.surface is Cylinder) && toolOf(it.body) == null }
}?.let { (held, moved) -> held to moved }

/** The one round face picked, a hole's or a boss's wall or a fillet, where it is not a tool's: to hold at a radius or a diameter. */
internal fun Session.roundToSize(): FaceKey? = (view.selection as? Selection.Faces)?.faces?.singleOrNull()
    ?.takeIf { toolOf(it.body) == null && (it.face.surface is Cylinder || isFillet(it)) }

/** Whether [key] is a fillet that runs round a rim, found as one on the solid it is a face of. */
private fun Session.isFillet(key: FaceKey): Boolean = key.face.surface is Torus &&
    view.drawing.scene.bodies.firstOrNull { it.id == key.body }?.let { Rounds.roundOf(it.body, key.face.name) } != null

/** How far round [face] lies from its axis, a fillet that runs round a rim from the middle of its own arc. */
private fun radiusOf(face: Face): Double = (face.surface as? Torus)?.minor ?: (face.surface as Cylinder).radius

/** Whether two round faces' axes run the same way, so one can lie on the other's. */
internal fun alongAxes(one: FaceKey, other: FaceKey): Boolean {
    val (a, b) = (one.face.surface as? Cylinder)?.frame?.z to (other.face.surface as? Cylinder)?.frame?.z
    return a != null && b != null && (a cross b).length <= Tolerance.DEFAULT.angular
}

/**
 * Holds [moved] to [held] as [holds] says, as a new constraint that keeps holding through every change made before it;
 * a distance starts at the one between them now, a radius or diameter at the face's own, open to type.
 */
internal fun Session.hold(held: FaceKey, moved: FaceKey, holds: FaceConstraintKind) {
    if (holds == FaceConstraintKind.DISTANCE || holds == FaceConstraintKind.COINCIDENT) return linkHold(held, moved, holds)
    val size = when (holds) {
        FaceConstraintKind.DISTANCE -> (moved.face.surface as Plane).let { plane ->
            startingSize(abs((held.face.surface as Plane).signedDistance(plane.frame.origin)))
        }
        FaceConstraintKind.RADIUS -> startingSize(radiusOf(moved.face))
        FaceConstraintKind.DIAMETER -> startingSize(2.0 * radiusOf(moved.face))
        else -> NONE
    }
    add(holds.word, FaceConstraintFeature(referenceOf(held), referenceOf(moved), holds, size))
}

/** The one number [holds] keeps, as the field it is typed in: a distance, a radius or a diameter; null for none. */
internal fun sizeOf(holds: FaceConstraintKind): SizeField? = when (holds) {
    FaceConstraintKind.DISTANCE -> SizeField.DISTANCE
    FaceConstraintKind.RADIUS -> SizeField.RADIUS
    FaceConstraintKind.DIAMETER -> SizeField.DIAMETER
    else -> null
}

/** The constraint holding one of [one] and [other] at a distance from the other, where there is one in force. */
internal fun Session.distanceHeld(one: FaceKey, other: FaceKey): Feature? {
    val faces = setOf(referenceOf(one), referenceOf(other))
    return part.features.lastOrNull { feature ->
        val held = feature.definition as? FaceConstraintFeature
        val holds = held?.holds == FaceConstraintKind.DISTANCE && setOf(held.held, held.moved) == faces
        holds && !feature.suppressed
    }
}

/**
 * A constraint's number drawn where it is, to type into there: a distance between its two faces, or a radius or
 * diameter across its round face.
 */
internal fun heldSize(definition: FaceConstraintFeature, scene: Scene): DrivenSize? {
    val field = sizeOf(definition.holds) ?: return null
    val moved = scene.faces.firstOrNull { it.face.name.value == definition.moved.value } ?: return null
    if (definition.holds.single) return roundSize(definition, field, moved)
    val held = scene.faces.firstOrNull { it.face.name.value == definition.held.value && it.face.surface is Plane }
    if (held == null || moved.face.surface !is Plane) return null
    val span = planesRelation(
        held.face.surface as Plane,
        faceMiddle(held),
        moved.face.surface as Plane,
        faceMiddle(moved),
        Units.onModel,
    ) as? Annotation.Span ?: return null
    return DrivenSize(field.label, definition.distance, span)
}

/** A radius drawn from a round face's axis to its rim, or a diameter across a rim, where the face is round. */
private fun roundSize(definition: FaceConstraintFeature, field: SizeField, face: FaceKey): DrivenSize? {
    val (middle, across) = spokeOf(face.face) ?: return null
    val drawn = if (field == SizeField.RADIUS) {
        Annotation.Radius(middle, middle + across, "R ${definition.distance}")
    } else {
        Annotation.Span(middle - across, middle + across, null, "\u2300 ${definition.distance}")
    }
    return DrivenSize(field.label, definition.distance, drawn)
}

/** A point on round [face]'s axis, a rim fillet's on the middle of its arc, and the way from there out to the face. */
private fun spokeOf(face: Face): Pair<Vec3, Vec3>? = when (val surface = face.surface) {
    is Cylinder -> (face.edges.firstOrNull { it.curve is Circle }?.curve as? Circle)?.let { it.frame.origin to it.frame.x * surface.radius }
    is Torus -> face.edges.firstOrNull()?.midpoint?.let { on ->
        val out = on - surface.frame.origin
        val round = (out - surface.frame.z * (out dot surface.frame.z)).normalized()
        (surface.frame.origin + round * surface.major).let { it to on - it }
    }
    else -> null
}

private fun referenceOf(face: FaceKey) = FaceReference(face.face.name.value)

private const val NONE = "0 mm"
