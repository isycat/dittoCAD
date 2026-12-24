package dittocad.kernel.construct

import dittocad.kernel.construct.OffsetMove.Companion.ACROSS
import dittocad.kernel.construct.OffsetMove.Companion.EDGE_SAMPLES
import dittocad.kernel.construct.OffsetMove.Companion.FITTED
import dittocad.kernel.construct.OffsetMove.Companion.REACH
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.topology.Face

/**
 * [ruled], this face's surface, as a B-spline over its own parameters, within a hundredth of the tolerance, along its
 * curves as far as the face reaches and a [REACH] of that on either way, and its rulings an [ACROSS] of their
 * length on past both curves: the offset of a ruled surface is no ruled surface, and a B-spline's is drawn over its
 * parameters. Its offset's face may end a little past the face's own, as one moved in ends past a face that stays.
 */
internal fun Face.ruledAsSpline(ruled: Ruled, tolerance: Tolerance): BSplineSurface {
    val along = edges.flatMap { edge ->
        (0..EDGE_SAMPLES).map { ruled.parameters(edge.curve.point(edge.start + (edge.end - edge.start) * it / EDGE_SAMPLES)).x }
    }
    val (low, high) = ruled.periodU?.let { 0.0 to it }
        ?: ((along.max() - along.min()) * REACH).let { reach -> along.min() - reach to along.max() + reach }
    // Where the face ends along the curves the fit is exact, so an edge across the face there moves as the faces beside it do.
    return ruled.asSpline(low, high, tolerance.linear * FITTED, listOf(along.min(), along.max()), -ACROSS..1.0 + ACROSS)
}
