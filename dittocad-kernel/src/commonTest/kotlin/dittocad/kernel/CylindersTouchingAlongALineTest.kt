package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Cylinders side by side, their axes parallel, touch along a line, from outside or one inside the other, as a coil's
 * turns touch along a helix. Whether they touch is told by how far apart their surfaces are, not by the side rounding
 * leaves them: one 1e-13 mm into the other was taken to cross it in two lines 7e-7 mm apart that no tracing can
 * follow. Within the tolerance either way they touch along one line on both; past it they cross in two, or miss.
 */
class CylindersTouchingAlongALineTest {
    private val tolerance = Tolerance.DEFAULT

    private fun upright(at: Double, radius: Double) = Cylinder(Frame(Vec3(at, 0.0, 0.0), Vec3.X, Vec3.Y), radius)

    /** The second cylinder's axis [apart] from the first's, of radius [radius], the first of radius 2. */
    private fun met(apart: Double, radius: Double) = intersect(upright(0.0, 2.0), upright(apart, radius), tolerance)

    @Test
    fun cylindersTouchingAlongALineDoSoHoweverRoundingLeftThem() {
        // From outside, 3 apart with radii 2 and 1; inside, 1 apart.
        for (off in listOf(0.0, 1e-13, -1e-13, 3e-8, -3e-8)) {
            for ((apart, radius) in listOf(3.0 to 1.0, 1.0 to 1.0, 0.5 to 2.5)) {
                val what = "radius $radius, ${apart + off} apart"
                val curves = assertIs<SurfaceIntersection.Curves>(met(apart + off, radius), what)
                assertEquals(1, curves.curves.size, "$what: one line")
                val line = assertIs<Line>(curves.curves.single(), what)
                assertEquals(curves.curves, curves.touching, "$what: a touch")
                listOf(upright(0.0, 2.0), upright(apart + off, radius)).forEach {
                    assertTrue(abs(it.signedDistance(line.origin)) <= tolerance.linear, "$what: on both")
                }
            }
        }
    }

    @Test
    fun pastTheToleranceTheyCrossOrMiss() {
        val crossing = assertIs<SurfaceIntersection.Curves>(met(3.0 - 1e-5, 1.0))
        assertEquals(2, crossing.curves.size, "into each other: two lines")
        assertTrue(crossing.touching.isEmpty())
        val missing = met(3.0 + 1e-5, 1.0)
        assertTrue((missing as? SurfaceIntersection.Curves)?.curves.orEmpty().isEmpty(), "apart: nothing, $missing")
    }
}
