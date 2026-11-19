package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.DisplacingWork
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.followed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A long curve of over a thousand control points, as a seam fitted very finely, follows a move with work growing with its
 * control points, not their cube: each point of it is drawn by a few controls next to each other, and the system that
 * moves them is solved within that band (a key ring's seam carried with its moved band took 8 s a move solved whole).
 */
class LongCurveDisplacingWorkTest {
    @Test
    fun aCurveOfOverAThousandControlsFollowsAMoveInWorkLinearInThem() {
        val curve = Circle(Frame.WORLD, RADIUS).asCubic(0.0, 1.5 * PI, FIT)
        assertTrue(curve.points.size > MANY, "the curve has over a thousand controls: ${curve.points.size}")
        val before = DisplacingWork.steps
        val moved = assertNotNull(curve.followed({ Vec3.Z * UP }, WITHIN), "the curve follows the move")
        val steps = DisplacingWork.steps - before
        assertTrue(steps <= curve.points.size * PER_CONTROL, "steps factoring its system: $steps for ${curve.points.size} controls")
        assertTrue(moved.point(PI).distanceTo(curve.point(PI) + Vec3.Z * UP) <= WITHIN, "the moved curve lies where the move takes it")
    }

    private companion object {
        const val RADIUS = 9.0
        const val FIT = 1e-9
        const val UP = 0.05
        const val WITHIN = 1e-7
        const val MANY = 1000

        /**
         * A cubic's point is drawn by four controls in a row, six where a join between its pieces is held in line with
         * its neighbours: a row of the factor takes at most 21 steps. Solved whole, the 1537 controls took over 6e8.
         */
        const val PER_CONTROL = 30L
    }
}
