package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The fold's bend across its axis, z = BEND / 2 · x² from its crest at x = 0, how far it reaches to one side, and how long it runs along y. */
private const val BEND = 5.0
private const val SIDE = 0.5
private const val RUN = 20.0

/** A fold as short as a filter's pleat is long: its bend along the axis, read over a piece, no more than its own size's. */
private const val SHORT_RUN = 5.0

/** How much less the fold rises at the far end of its run than at the near: its columns turn along it. */
private const val EASING = 0.98

/** The cone about y the fold rests nearly level in: its radius, how far its top lies above the fold's, and how it widens. */
private const val RADIUS = 50.0
private const val ABOVE = 4e-5
private const val WIDENING = 1e-6

private const val ON_BOTH = 1e-9
private const val SAMPLES = 200

/** The most steps tried along the curve, about a quarter above what they take: along the long fold, the short and the easing. */
private const val STEPS = 600L
private const val SHORT_STEPS = 120L
private const val EASING_STEPS = 800L

/**
 * Half a pleat's fold, bent sharply across and not at all along its axis, met by a cone about that axis that rests on it
 * nearly level, at a sine of about 0.02, as a filter's pleats meet its housing. Both bend along the curve hardly at all:
 * steps proven from how sharply either bends across, over the sine, were tried 1.3 million times along these 20 mm, and
 * a fold's own bound along its axis counted its columns turning out of its tangent plane, as they do across a fold, as
 * though they turned within it, five times as many. A piece of a fold only 5 mm long that bent along its axis by less
 * than the surface's own size bends was taken as settled, not halved, however little the steps asked of it: 17,055
 * steps, where 6,795 are proven. Each piece's tangents were taken as far off its axis as the column across the fold
 * turns over it, which a tangent along the axis hardly takes: 8,160 steps along the long fold and 6,795 along the short,
 * where 482 and 93 are proven. A fold whose bend eases along it, its tangents so taken along the axis alone, was halved
 * too little for a curve running a hair off it.
 */
class FoldMetAlongItsAxisTest {
    private fun fold(run: Double, easing: Double = 1.0): BSplineSurface {
        val across = listOf(Vec3.ZERO, Vec3(SIDE / 2, 0.0, 0.0), Vec3(SIDE, 0.0, BEND / 2 * SIDE * SIDE))
        return BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            across.map { listOf(it, Vec3(it.x, run, it.z * easing)) },
        )
    }

    @Test
    fun aFoldMetAlongItsAxisNearlyLevelIsTracedInStepsAsLongAsItRunsStraight() = metAlongItsAxis(RUN, STEPS)

    @Test
    fun aShortFoldIsHalvedAsFarAsItsStepsAskThoughItBendsLessThanItsSize() = metAlongItsAxis(SHORT_RUN, SHORT_STEPS)

    @Test
    fun aFoldWhoseBendEasesAlongItIsHalvedForStepsOffItsAxis() = metAlongItsAxis(RUN, EASING_STEPS, EASING)

    private fun metAlongItsAxis(run: Double, most: Long, easing: Double = 1.0) {
        val fold = fold(run, easing)
        val housing = Cone(Frame.fromZ(Vec3(0.0, 0.0, ABOVE - RADIUS), Vec3.Y), RADIUS, WIDENING)
        val region = Aabb(Vec3(0.0, 0.0, -1.0), Vec3(SIDE, run, 1.0))
        val before = TracingWork.stepLengths
        val met = intersect(housing, fold, Tolerance.DEFAULT, region).let { assertIs<SurfaceIntersection.Curves>(it, "$it") }
        val steps = TracingWork.stepLengths - before
        val curves = met.curves.map { assertIs<IntersectionCurve>(it) }
        assertTrue(curves.size == 1, "one curve beside the fold's crest: ${curves.size}")
        curves.forEach { curve ->
            (0..SAMPLES).map { curve.point(curve.knots.last() * it / SAMPLES) }.forEach {
                assertTrue(abs(housing.signedDistance(it)) + abs(fold.signedDistance(it)) < ON_BOTH, "$it lies on both")
            }
        }
        assertTrue(steps <= most, "the curve took $steps steps")
    }
}
