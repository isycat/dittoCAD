package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Where two surfaces meet nearly flush, the walk along their meeting proves each step from how the two bend relative
 * to each other, so the steps it takes grow as one over the root of the crossing sine. Proved from each surface's
 * sharpest bend alone they grew as one over the sine: 8,430 steps for a round met by a level at a sine of 1/160, and a
 * half shaft's fillet took 20,052 for its centre path. Counted, never timed.
 */
class NearlyFlushStepsTest {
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

    /** The steps along the whole curve where a level at height [low] meets the round, and the sine they cross at. */
    private fun walked(low: Double): Pair<Long, Double> {
        val across = sqrt(2 * ROUND * low - low * low)
        val steps = TracingWork.walkSteps
        assertNotNull(Marcher(Meeting(level(low), round()), REGION, emptyList()).trace(Vec3(RUN / 2, across, low)), "the curve")
        return (TracingWork.walkSteps - steps) to across / ROUND
    }

    @Test
    fun aNearlyFlushWalksStepsGrowAsOneOverTheRootOfTheSine() {
        val (steep, steepSine) = walked(LOW)
        val (shallow, shallowSine) = walked(LOW / SHALLOWER)
        val grown = sqrt(steepSine / shallowSine)
        assertTrue(
            shallow <= steep * grown,
            "$shallow steps at a sine of $shallowSine, $steep at $steepSine: no more than $grown times as many",
        )
    }

    private companion object {
        const val ROUND = 2.0
        const val RUN = 6.0

        // A level crossing the round's floor at a sine of 1/20, below which a meeting counts as nearly flush, and one 64 times lower, crossing at 1/160.
        const val LOW = ROUND / 800
        const val SHALLOWER = 64.0
        val REGION = Aabb(Vec3(0.0, -ROUND, -ROUND), Vec3(RUN, ROUND * 3, ROUND * 2))
    }
}
