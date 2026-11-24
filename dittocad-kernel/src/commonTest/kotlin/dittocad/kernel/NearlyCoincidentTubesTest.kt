package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Two tubes about spines close beside each other, as two fillets of one size on a face's two rims are where each is
 * a little over half the face's width, cross at an angle as small as the spines are near: a search whose cells must
 * be that small for the tubes' own bends to show where they cross covered the whole curve in cells a few thousandths
 * of a millimetre wide and was refused as too intricate. The difference of the squared distances from the two spines
 * changes there as slowly as the spines part, and shows far larger cells clear of the curve or crossed by it once.
 */
class NearlyCoincidentTubesTest {
    /** Two fillets of 1.02 mm about ellipses 0.04 mm apart, a 15° slanted top's rims round a corner, meet along the top and the bottom. */
    @Test
    fun pipesAboutEllipsesCloseBesideEachOtherMeetAlongTwoCurves() {
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
        val outer = Ellipse(frame, 11.408743508, 11.02)
        val inner = Ellipse(frame, 11.367332461, 10.98)
        val region = Aabb(Vec3(0.0, 0.0, -RADIUS * 1.1), Vec3(12.0, 12.0, RADIUS * 1.1))
        val curves = met(pipe(outer), pipe(inner), region, BESIDE_CELLS)
        assertEquals(2, curves.size, "the tubes meet along the top and the bottom")
    }

    /** A straight fillet and one round a circle of 12 mm whose spine crosses the line at 0.8°: they touch where the spines cross. */
    @Test
    fun tubesAboutSpinesCrossingAtAShallowAngleMeetThroughWhereTheyTouch() {
        val line = Cylinder(Frame(Vec3(0.0, SPINE - SAG, 0.0), Vec3.Y, Vec3.Z), RADIUS)
        val round = pipe(Circle(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), SPINE))
        val region = Aabb(Vec3(0.0, SPINE - 2.0, -RADIUS * 1.1), Vec3(1.0, SPINE, RADIUS * 1.1))
        assertTrue(met(line, round, region, CROSSING_CELLS).isNotEmpty(), "the tubes meet")
    }

    /**
     * A fillet's ball of 1.6 mm rolling past a round of 4 mm, their spines circles 0.01 mm off centre whose least
     * distance is the two radii together: the tubes touch at one point and part as slowly as the square of the way
     * from it, a thousandth of a millimetre at 2 mm off. Cells about the touch showed the two surfaces' bends leave
     * them apart only once a hundred times smaller than their distance from it, at every size down to the smallest,
     * and the search was refused as too intricate.
     */
    @Test
    fun tubesTouchingFromOutsideAtAPointMeetThereAlone() {
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
        val round = Pipe(Circle(frame, ROUND_SPINE), ROUND, Plane(frame), 0.0)
        val path = Circle(Frame(Vec3(-OFF_CENTRE, 0.0, 0.0), Vec3.X, Vec3.Y), ROUND_SPINE + ROUND + BALL + OFF_CENTRE)
        val ball = Pipe(path, BALL, Plane(frame), 0.0)
        val region = Aabb(Vec3(ROUND_SPINE, -ROUND_SPINE, -BALL), Vec3(ROUND_SPINE + ROUND + BALL, ROUND_SPINE, BALL))
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(round, ball, Tolerance.DEFAULT, region), "the tubes meet")
        val cells = TracingWork.cells - before
        assertTrue(met.curves.isEmpty(), "the tubes cross nowhere: ${met.curves}")
        val touch = Vec3(ROUND_SPINE + ROUND, 0.0, 0.0)
        val atTouch = met.crossings.all { it.distanceTo(touch) <= Tolerance.DEFAULT.linear }
        assertTrue(met.crossings.isNotEmpty() && atTouch, "they touch at $touch: ${met.crossings}")
        assertTrue(cells <= TOUCHING_CELLS, "$cells cells were searched")
    }

    private fun pipe(spine: Curve) = Pipe(spine, RADIUS, Plane(Frame(Vec3(0.0, 0.0, RADIUS), Vec3.X, Vec3.Y)), 0.0)

    /** Where [a] and [b] meet in [region], each curve's points checked on both, searching no more than [most] cells. */
    private fun met(a: Surface, b: Surface, region: Aabb, most: Long): List<Curve> {
        val before = TracingWork.cells
        val met = intersect(a, b, Tolerance.DEFAULT, region)
        val found = assertIs<SurfaceIntersection.Curves>(met, "the tubes meet: $met")
        val cells = TracingWork.cells - before
        assertTrue(cells <= most, "$cells cells were searched")
        found.curves.forEach { curve ->
            val span = when (curve) {
                is IntersectionCurve -> curve.knots.last()
                else -> assertIs<TouchingBranch>(curve).span
            }
            (0..SAMPLES).map { curve.point(span * it / SAMPLES) }.forEach { p ->
                val off = maxOf(abs(a.signedDistance(p)), abs(b.signedDistance(p)))
                assertTrue(off <= Tolerance.DEFAULT.linear, "a curve's point at $p lies $off off a surface")
            }
        }
        return found.curves
    }

    private companion object {
        const val RADIUS = 1.02
        const val SPINE = 12.0

        /** How far inside the circle the straight spine runs: it crosses at an angle of √(2 × 0.001 / 12). */
        const val SAG = 0.001
        const val SAMPLES = 32

        /** The most cells the ellipses' tubes are searched in: 31,489 measured; refused past 200,000 before. */
        const val BESIDE_CELLS = 40_000L

        /** The most for the crossing spines' tubes, where cells close in on the two points they touch at: 73,349 measured. */
        const val CROSSING_CELLS = 90_000L

        const val ROUND_SPINE = 6.0
        const val ROUND = 4.0
        const val BALL = 1.6
        const val OFF_CENTRE = 0.01

        /** The most for tubes touching at a point, told apart by their spines' distance: 12,563 measured; refused past 200,000 before. */
        const val TOUCHING_CELLS = 16_000L
    }
}
