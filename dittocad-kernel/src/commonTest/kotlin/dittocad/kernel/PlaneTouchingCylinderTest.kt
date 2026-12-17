package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A cylinder lying on a plane touches it along a line however rounding leaves it, as cylinders side by side do. Under a
 * tolerance loosened for a file's faces, one reaching further into the plane crosses it in two lines, as a hole drilled
 * beside a nut's top face reaches 2e-5 mm through it: taken for one touching line, the hole's cuts with the faces beside
 * it ended where the two lines are, a hundredth of a millimetre from the one line, and the cut was refused.
 */
class PlaneTouchingCylinderTest {
    private val plane = Plane(Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y))

    /** A cylinder along x of [radius], reaching [into] the plane z = 0 from above. */
    private fun lying(radius: Double, into: Double) = Cylinder(Frame(Vec3(0.0, 0.0, radius - into), Vec3.Y, Vec3.Z), radius)

    private fun met(radius: Double, into: Double, tolerance: Tolerance) =
        assertIs<SurfaceIntersection.Curves>(intersect(plane, lying(radius, into), tolerance), "$radius, $into in")

    @Test
    fun aCylinderWithinRoundingOfThePlaneTouchesIt() {
        for (tolerance in listOf(Tolerance.DEFAULT, Tolerance(linear = 4e-5))) {
            for (into in listOf(0.0, 1e-13, -1e-13, 3e-8)) {
                val curves = met(2.0, into, tolerance)
                assertEquals(1, curves.curves.size, "$into in: one line")
                assertEquals(curves.curves, curves.touching, "$into in: a touch")
            }
        }
    }

    @Test
    fun underALooseToleranceACylinderReachingInCrossesThePlaneInTwoLines() {
        val loose = Tolerance(linear = 4e-5)
        val into = 2e-5
        val cylinder = lying(1.0, into)
        val curves = met(1.0, into, loose)
        assertEquals(2, curves.curves.size, "two lines")
        assertTrue(curves.touching.isEmpty(), "not a touch")
        val (one, other) = curves.curves.map { assertIs<Line>(it).origin }
        assertEquals(2 * sqrt(2 * into - into * into), one.distanceTo(other), Tolerance.DEFAULT.linear, "as far apart as the cylinder dips")
        listOf(one, other).forEach { point ->
            assertTrue(abs(plane.signedDistance(point)) <= Tolerance.DEFAULT.linear, "on the plane")
            assertTrue(abs(cylinder.signedDistance(point)) <= Tolerance.DEFAULT.linear, "on the cylinder")
        }
    }

    @Test
    fun twoLinesWithinTheLooseToleranceOfEachOtherAreOneTouch() {
        val curves = met(1e-3, 2e-7, Tolerance(linear = 4e-5))
        assertEquals(1, curves.curves.size)
        assertEquals(curves.curves, curves.touching)
    }
}
