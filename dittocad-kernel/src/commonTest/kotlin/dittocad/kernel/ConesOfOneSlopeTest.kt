package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Two cones of one slope about parallel axes: all they share lies in one plane, so they meet in closed form. */
class ConesOfOneSlopeTest {
    private val wide = Cone(Frame.WORLD, WIDE, SLOPE)
    private val region = Aabb(Vec3(-REACH, -REACH, -HEIGHT), Vec3(REACH, REACH, HEIGHT))

    private fun met(other: Cone) = assertIs<SurfaceIntersection.Curves>(intersect(wide, other, Tolerance.DEFAULT, region))

    private fun assertOnBoth(met: SurfaceIntersection.Curves, other: Cone, at: List<Double> = listOf(-0.5, 0.0, 0.5)) =
        met.curves.forEach { curve ->
            at.map(curve::point).forEach { p ->
                assertTrue(
                    abs(wide.signedDistance(p)) < 1e-9 && abs(other.signedDistance(p)) < 1e-9,
                    "a point of the curve lies on both cones: $p",
                )
            }
        }

    /** A narrower cone that widens the same way, set aside so that the two cross: one curve, in a plane. */
    @Test
    fun conesWideningTheSameWayCrossInOneCurve() {
        val other = Cone(Frame(Vec3(WIDE, 0.0, 0.0), Vec3.X, Vec3.Y), NARROW, SLOPE)
        val met = met(other)
        assertEquals(1, met.curves.size, "curves where the cones cross:")
        assertTrue(met.touching.isEmpty(), "the cones cross, and do not touch")
        assertOnBoth(met, other)
    }

    /** A cone about the opposite axis that narrows where the first widens, as a notch's chamfer beside a rim's. */
    @Test
    fun conesWideningOppositeWaysCrossInOneCurve() {
        val other = Cone(Frame(Vec3(WIDE, 0.0, 0.0), Vec3.X, -Vec3.Y), NARROW, SLOPE)
        val met = met(other)
        assertEquals(1, met.curves.size, "curves where the cones cross:")
        assertOnBoth(met, other)
    }

    /** A narrower cone inside the first, their sides one line: they touch along it and cross nowhere. */
    @Test
    fun conesWithOneLineInCommonTouchAlongIt() {
        val other = Cone(Frame(Vec3(WIDE - NARROW, 0.0, 0.0), Vec3.X, Vec3.Y), NARROW, SLOPE)
        val met = met(other)
        assertEquals(1, met.curves.size, "the line the cones touch along:")
        assertEquals(met.curves, met.touching, "the cones touch there")
        // The line runs from the first cone's apex through the other's: both cones' sides lie past the second.
        assertOnBoth(met, other, listOf(WIDE, 2 * WIDE))
    }

    /**
     * A cone about the opposite axis that opens towards the first, one line of each the same between their two
     * apexes, as a rim's chamfer runs smoothly into a notch's: they touch along it.
     */
    @Test
    fun conesOpeningTowardsEachOtherTouchBetweenTheirApexes() {
        val other = Cone(Frame(Vec3(WIDE + NARROW, 0.0, 0.0), Vec3.X, -Vec3.Y), NARROW, SLOPE)
        val met = met(other)
        assertEquals(1, met.curves.size, "the line the cones touch along:")
        assertEquals(met.curves, met.touching, "the cones touch there")
        // From the first cone's apex, the second's lies further than WIDE along the line.
        assertOnBoth(met, other, listOf(WIDE / 2, WIDE))
    }

    private companion object {
        const val WIDE = 10.0
        const val NARROW = 3.0
        const val SLOPE = 1.0
        const val REACH = 30.0
        const val HEIGHT = 5.0
    }
}
