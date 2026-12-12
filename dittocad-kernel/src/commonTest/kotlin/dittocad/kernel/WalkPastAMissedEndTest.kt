package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A walk that heads for a point a surface closes to and does not reach it asks whether it can end there again only once
 * it has come half as near: each ask searches both sheets at points along the way. A walk creeping towards the end of
 * a fillet's centre path, where its faces' offsets touch a little short of it, asked thousands of times in shortening
 * steps, two thirds of the fillet's whole work. Counted, never timed.
 */
class WalkPastAMissedEndTest {
    /** A round of [ROUND] along x for [RUN], a rational B-spline: across it a quarter circle from a floor up to a wall. */
    private fun round(): BSplineSurface {
        val quarter = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, ROUND, 0.0), Vec3(0.0, ROUND, ROUND))
        val along = (0..3).map { Vec3(RUN * it / 3, 0.0, 0.0) }
        return BSplineSurface(
            2,
            3,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            cubicKnots(1),
            quarter.map { at -> along.map { it + at } },
            listOf(1.0, sqrt(0.5), 1.0).map { w -> List(along.size) { w } },
        )
    }

    /** A flat B-spline at height [z], wider and longer than the round, crossing it just above its floor: nearly flush. */
    private fun level(z: Double): BSplineSurface {
        val corner = Vec3(-1.0, -1.0, z)
        val (first, second) = Vec3(RUN + 2.0, 0.0, 0.0) to Vec3(0.0, ROUND + 2.0, 0.0)
        return BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(corner, corner + second), listOf(corner + first, corner + first + second)),
        )
    }

    @Test
    fun aWalkAsksAnEndItMissesOnlyEachTimeItComesHalfAsNear() {
        val across = sqrt(2 * ROUND * LOW - LOW * LOW)
        val seed = Vec3(RUN / 2, across, LOW)
        // Beside the curve ahead of the seed, on the level but off the round: no walk ends there.
        val missed = Vec3(RUN / 2 + ROUND / 2, across + OFF, LOW)
        val (arrivals, steps) = TracingWork.arrivals to TracingWork.walkSteps
        assertNotNull(Marcher(Meeting(level(LOW), round()), REGION, listOf(missed)).trace(seed), "the curve is followed past the point")
        val (asked, taken) = (TracingWork.arrivals - arrivals) to (TracingWork.walkSteps - steps)
        // From the furthest a walk asks from, a step's length, to as near as the curve passes, halving each time.
        val halvings = ln(REGION.size.length * Marcher.FIRST_STEP / OFF) / ln(2.0)
        assertTrue(taken > halvings * 2, "the nearly flush walk takes many steps ($taken) past the point")
        assertTrue(asked <= halvings + 1, "the point is asked $asked times in $taken steps: no more than once a halving, $halvings")
    }

    private companion object {
        const val ROUND = 2.0
        const val RUN = 6.0
        const val LOW = ROUND / 200
        const val OFF = 1e-3
        val REGION = Aabb(Vec3(0.0, -ROUND, -ROUND), Vec3(RUN, ROUND * 3, ROUND * 2))
    }
}
