package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.sphere
import dittocad.viewport.FaceKey

/**
 * The handle that drags a ball's radius, as it is made and whenever it is picked after: out from its centre on the screen's [right], where its
 * radius and centre evaluate with [parameters]; none for any other feature. [scope] is where its element stands.
 */
internal fun ballHandlesOf(feature: Feature, parameters: Map<String, Quantity>, right: Vec3, scope: Vec3): List<Handle> {
    val definition = feature.definition as? ImportedFeature ?: return emptyList()
    val ball = definition.sphere ?: return emptyList()
    val radius = lengthOf(ball.radius, parameters) ?: return emptyList()
    val (x, y, z) = definition.origin.map { lengthOf(it, parameters) ?: return emptyList() }
    val out = right.normalized()
    val moves = termOf(Target.Size(SizeField.RADIUS), ball.radius, parameters, 1.0)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
    return listOf(Handle(HandleName.RADIUS, scope + Vec3(x, y, z) + out * radius, out, radius, moves))
}

/**
 * The handle a picked [face] of a ball made by [maker] shows: its radius, out from its centre through the face's middle,
 * however many pieces its surface is in; null for a face of anything else. A click on the ball's surface sizes it, as
 * its radius dragged does, never a face move of a piece of it (checked in the exe, 2026-11-16).
 */
internal fun Session.ballFaceHandles(face: FaceKey, maker: FeatureId, mesh: FaceMesh?): List<Handle>? {
    val feature = part.featureOrNull(maker)?.takeIf { (it.definition as? ImportedFeature)?.sphere != null } ?: return null
    val middle = mesh?.let { middleOf(face.face, it) } ?: return null
    return ballHandlesOf(feature, evaluation.parameters.inScope, face.face.normalAt(middle), evaluation.offsetOf(feature.element))
        .takeIf { it.isNotEmpty() }
}
