// It places handles on the part's own faces, which are drawn where their solids stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.sphere
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The handle that drags a ball's radius, as it is made and whenever it is picked after (owner, 2026-11-16): on its
 * surface out from its centre along [way], or, where null, the way clear of the axes for each view ([clearOfAxes]),
 * where its radius and centre evaluate with [parameters]; none for any other feature. [scope] is where its element
 * stands, which carries its centre.
 */
internal fun ballHandlesOf(feature: Feature, parameters: Map<String, Quantity>, way: Vec3?, scope: Transform): List<Handle> {
    val definition = feature.definition as? ImportedFeature ?: return emptyList()
    val ball = definition.sphere ?: return emptyList()
    val radius = lengthOf(ball.radius, parameters) ?: return emptyList()
    val (x, y, z) = definition.origin.map { lengthOf(it, parameters) ?: return emptyList() }
    val centre = scope.point(Vec3(x, y, z))
    val moves = termOf(Target.Size(SizeField.RADIUS), ball.radius, parameters, 1.0)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
    val turning = Turning(centre, radius, { right, up -> clearOfAxes(right, up).normalized() }).takeIf { way == null }
    val out = way?.normalized()
    val (at, towards) = turning?.placed(HandleSight.NONE) ?: (centre + checkNotNull(out) * radius to out)
    return listOf(Handle(HandleName.RADIUS, at, towards, radius, moves, turning = turning))
}

/**
 * The way on the screen a ball's radius handle points out from its centre, so it sits on the ball's outline clear of
 * the move handle's arrows there (checked in the exe, 2026-11-16: it lay under them, hard to grab): of the ways in
 * the view whose screen's [right] and [up] are these, the one farthest from each model axis as drawn, the nearer to up and right where two are as far.
 */
internal fun clearOfAxes(right: Vec3, up: Vec3): Vec3 {
    // Each model axis as drawn, read one at a time: as lists of pairs and triples, asked again every frame the view
    // turns with a ball picked, they were garbage of their own.
    var best = 0.0
    var bestScore = Double.NEGATIVE_INFINITY
    for (way in 0 until WAYS) {
        val angle = 2 * PI * way / WAYS
        // Two doubles, never a pair: a pair boxes both, 2 KB a frame (BenchFrameProbe 2026-11-17).
        val x = cos(angle)
        val y = sin(angle)
        var apart = Double.POSITIVE_INFINITY
        for (axis in 0 until 3) {
            val ax = right.along(axis)
            val ay = up.along(axis)
            val length = hypot(ax, ay)
            if (length > SEEN_END_ON) apart = minOf(apart, 1 - abs(x * ax + y * ay) / length)
        }
        val score = (if (apart.isInfinite()) 1.0 else apart) + UP_RIGHT * (x + y)
        if (score > bestScore) {
            bestScore = score
            best = angle
        }
    }
    return right * cos(best) + up * sin(best)
}

/** This vector's part along model axis [axis]: what the axis's unit vector, dotted with it, gives. */
private fun Vec3.along(axis: Int): Double = when (axis) {
    0 -> x
    1 -> y
    else -> z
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
    return ballHandlesOf(feature, evaluation.parameters.inScope, face.face.normalAt(middle), evaluation.frameOf(feature.element))
        .takeIf { it.isNotEmpty() }
}
