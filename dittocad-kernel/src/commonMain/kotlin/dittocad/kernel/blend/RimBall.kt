package dittocad.kernel.blend

import dittocad.kernel.geometry.ARC_PER_CHORD
import dittocad.kernel.geometry.CROSSING
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.PIECE_BEND
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.PipeSectionWork
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.nextDown
import kotlin.math.nextUp

internal class RimBall(val parameter: Double, val centre: Vec3)

// On a plane the ball through the rim's middle is a point of both surfaces. A crossing there is already nearest.
internal fun Pipe.rollToTip(offset: Surface, region: Aabb, ball: RimBall, ends: Pair<Vec3, Vec3>, fit: Tolerance): IntersectionCurve? {
    val plane = offset as? Plane ?: return null
    val rim = (spine as? IntersectionCurve)?.takeUnless { varies } ?: return null
    val clear = crossesAlone(plane, rim, ball, fit.linear)
    return if (clear) followedTip(plane, region, ball.centre, ends, fit) else null
}

private fun Pipe.crossesAlone(plane: Plane, rim: IntersectionCurve, ball: RimBall, reach: Double): Boolean {
    val t = rim.parameter(ball.centre)
    if (t <= 0.0 || t >= rim.trace.lengths.last()) return false
    val foot = rim.point(t)
    val radial = ball.centre - foot
    val distance = radial.length
    val onBoth = abs(plane.signedDistance(ball.centre)) <= reach && abs(distance - radius) <= reach
    if (!onBoth || distance <= reach || foot.distanceTo(rim.point(ball.parameter)) > reach) return false
    val sine = (plane.frame.z cross radial).length / distance
    // Within reach the plane section is a graph of slope below one if its normal turns by less than half this sine.
    return sine >= CROSSING && rim.turnWithin(ball, distance, reach) * 2 < sine
}

private fun Pipe.followedTip(plane: Plane, region: Aabb, centre: Vec3, ends: Pair<Vec3, Vec3>, fit: Tolerance): IntersectionCurve? =
    branchNear(plane, this, centre, region)?.takeIf { branch ->
        fun miss(p: Vec3) = branch.point(branch.parameter(p)).distanceTo(p)
        val gap = miss(centre)
        // Between two points this close, each half of the graph spans at most gap and runs no further than its diagonal.
        gap + hypot(gap, gap) <= fit.linear && miss(ends.first) <= fit.linear && miss(ends.second) <= fit.linear
    }

// Chord interpolation error is at most curvature times arc length squared over eight, even on nearly straight arcs.
private fun Vec3.padding(): Double {
    val chord = ((abs(x).nextUp() + abs(y).nextUp()).nextUp() + abs(z).nextUp()).nextUp()
    val halfArc = (chord * ARC_PER_CHORD / 2).nextUp()
    val halfTurn = PIECE_BEND / 2
    return (halfArc * halfTurn / 2).nextUp()
}

private fun IntersectionCurve.turnWithin(ball: RimBall, distance: Double, reach: Double): Double {
    val at = ball.parameter
    val interior = at > 0.0 && at < trace.lengths.last()
    if (!trace.regularChords || trace.closed || !interior) return Double.POSITIVE_INFINITY
    // The point is at most distance + reach from its foot. The centre is at most reach further from that foot.
    val outer = (distance.nextUp() + 2 * reach).nextUp()
    val near = trace.chords.where { it.contains(ball.centre, (outer + it.size.padding()).nextUp()) }.toSet()
    PipeSectionWork.read(near.size)
    val inside = 0 !in near && trace.pieces.lastIndex !in near && trace.pieceAt(at).index in near
    if (!inside || near.count { it - 1 !in near } != 1) return Double.POSITIVE_INFINITY
    val along = near.maxOf { index ->
        val piece = trace.pieces[index]
        val far = maxOf(ball.centre.distanceTo(piece.start.point), ball.centre.distanceTo(piece.end.point))
        // Half squared distance has second derivative at least this much. Positive throughout, it picks a unique foot.
        val pad = (piece.end.point - piece.start.point).padding()
        val bound = ((far.nextUp() + reach).nextUp() + pad).nextUp()
        val least = (1.0 - (piece.curvature * bound).nextUp()).nextDown()
        if (least > 0.0) (piece.curvature / least).nextUp() else Double.POSITIVE_INFINITY
    }
    return (reach * maxOf(along, (1.0 / (distance.nextDown() - reach).nextDown()).nextUp())).nextUp()
}
