package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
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

/**
 * Holds [moved] to [held] as [holds] says, as a new constraint that keeps holding through every change made before it;
 * a distance starts at the one between them now, open to type.
 */
internal fun Session.hold(held: FaceKey, moved: FaceKey, holds: FaceConstraintKind) {
    val distance = (moved.face.surface as Plane).let { plane ->
        startingSize(abs((held.face.surface as Plane).signedDistance(plane.frame.origin)))
    }
    val definition = FaceConstraintFeature(
        referenceOf(held),
        referenceOf(moved),
        holds,
        if (holds ==
            FaceConstraintKind.DISTANCE
        ) {
            distance
        } else {
            NONE
        },
    )
    add(holds.word, definition)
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

/** A distance constraint's distance drawn between its two faces in [scene], to type into where it is drawn. */
internal fun heldSize(definition: FaceConstraintFeature, scene: Scene): DrivenSize? {
    fun find(face: FaceReference) = scene.faces.firstOrNull { it.face.name.value == face.value && it.face.surface is Plane }
    val held = find(definition.held)?.takeIf { definition.holds == FaceConstraintKind.DISTANCE }
    val moved = find(definition.moved)
    if (held == null || moved == null) return null
    val span = planesRelation(
        held.face.surface as Plane,
        faceMiddle(held),
        moved.face.surface as Plane,
        faceMiddle(moved),
        Units.onModel,
    ) as? Annotation.Span ?: return null
    return DrivenSize(SizeField.DISTANCE.label, definition.distance, span)
}

private fun referenceOf(face: FaceKey) = FaceReference(face.face.name.value)

private const val NONE = "0 mm"
