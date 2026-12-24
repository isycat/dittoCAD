package dittocad.kernel

import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.curvatureNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A fillet's pipe whose centre path bends tighter than its radius folds only off the arc between its contacts: on the
 * arc it bends by a bound read from the path's pieces, each read once. A traced path round a small ball where a plane
 * cuts it, with a pipe wider than the path's radius: out between the ball and the plane the pipe is bounded; on the far
 * side of the path, where the tube folds through its own centre line, it is not.
 */
class PipeRingBoundTest {
    private val ball = Sphere(Frame.WORLD, BALL)
    private val plane = Plane(Frame.WORLD)
    private val start = Vec3(BALL, 0.0, 0.0)
    private val spine = assertNotNull(branchNear(ball, plane, start, Aabb(Vec3(-REGION, -REGION, -REGION), Vec3(REGION, REGION, REGION))))
    private val pipe = Pipe(spine, RADIUS, plane, -PI)

    @Test
    fun onItsArcAPipeBentTighterThanItsPathIsBoundedOffItNot() {
        assertTrue(spine.curvatureNear(start, RADIUS) * RADIUS >= 1.0, "the path bends tighter than the pipe is wide")
        val out = (Vec3(1.0, 0.0, 1.0) / sqrt(2.0)) * RADIUS
        val onArc = pipe.curvatureBound(start + out, REACH)
        assertTrue(onArc.isFinite() && onArc >= 1.0 / RADIUS, "bounded between the ball and the plane: $onArc")
        val folded = start - Vec3(RADIUS, 0.0, 0.0)
        assertEquals(Double.POSITIVE_INFINITY, pipe.curvatureBound(folded, REACH), "unbounded where the tube folds")
    }

    /** On the far side of the path from the middle it bends round, the tube is drawn apart and not together. */
    @Test
    fun awayFromWhereItsPathBendsToThePipeBendsAsItsBallDoes() {
        val outside = pipe.curvatureBound(start + Vec3(RADIUS, 0.0, 0.0), REACH)
        assertEquals(1.0 / RADIUS, outside, REACH, "round its ball, and less along its path")
    }

    @Test
    fun eachPieceOfThePathIsReadOnce() {
        val p = start + (Vec3(1.0, 0.0, 1.0) / sqrt(2.0)) * RADIUS
        pipe.curvatureBound(p, REACH)
        val (pieces, knots) = TraceWork.ringPieces to TraceWork.ringKnots
        pipe.curvatureBound(p, REACH)
        assertEquals(0L, TraceWork.ringPieces - pieces, "no piece read again")
        assertEquals(0L, TraceWork.ringKnots - knots, "no knot read again")
    }

    private companion object {
        const val BALL = 0.3
        const val RADIUS = 0.35
        const val REGION = 1.0
        const val REACH = 1e-4
    }
}
