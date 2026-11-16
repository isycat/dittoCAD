package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.sphere
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The handle that drags a ball's radius, as it is made and whenever it is picked after: on its surface out from its centre along [way], where
 * its radius and centre evaluate with [parameters]; none for any other feature. [scope] is where its element stands.
 */
internal fun ballHandlesOf(feature: Feature, parameters: Map<String, Quantity>, way: Vec3, scope: Vec3): List<Handle> {
    val definition = feature.definition as? ImportedFeature ?: return emptyList()
    val ball = definition.sphere ?: return emptyList()
    val radius = lengthOf(ball.radius, parameters) ?: return emptyList()
    val (x, y, z) = definition.origin.map { lengthOf(it, parameters) ?: return emptyList() }
    val out = way.normalized()
    val moves = termOf(Target.Size(SizeField.RADIUS), ball.radius, parameters, 1.0)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
    return listOf(Handle(HandleName.RADIUS, scope + Vec3(x, y, z) + out * radius, out, radius, moves))
}

/**
 * The way on the screen a ball's radius handle points out from its centre, so it sits on the ball's outline clear of
 * the move handle's arrows there (checked in the exe, 2026-11-16: it lay under them, hard to grab): of the ways in
 * [camera]'s view, the one farthest from each model axis as drawn, the nearer to up and right where two are as far.
 */
internal fun clearOfAxes(camera: Camera): Vec3 {
    val (right, up) = camera.right to camera.up
    val drawn = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { it.dot(right) to it.dot(up) }
        .map { (x, y) -> Triple(x, y, hypot(x, y)) }.filter { it.third > SEEN_END_ON }
    val ways = (0 until WAYS).map { 2 * PI * it / WAYS }
    val best = ways.maxBy { angle ->
        val (x, y) = cos(angle) to sin(angle)
        val apart = drawn.minOfOrNull { (ax, ay, length) -> 1 - abs(x * ax + y * ay) / length } ?: 1.0
        apart + UP_RIGHT * (x + y)
    }
    return right * cos(best) + up * sin(best)
}

// The ways out a ball's radius handle is tried along, round the screen; an axis drawn shorter than this share of its
// length is seen end on, and in no handle's way; how much up and right counts between ways equally clear.
private const val WAYS = 24
private const val SEEN_END_ON = 0.2
private const val UP_RIGHT = 1e-3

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
