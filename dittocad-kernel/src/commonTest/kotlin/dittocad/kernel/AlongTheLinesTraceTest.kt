package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two cylinders about nearly parallel axes meet in long loops that run nearly along their lines: the loops bend as
 * little as they do, not as much as the cylinders do around, and are traced in pieces as long as their own bend allows.
 */
class AlongTheLinesTraceTest {
    private fun loops(angle: Double): List<IntersectionCurve> {
        val first = Cylinder(Frame.WORLD, RADIUS)
        val second = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3(sin(angle), 0.0, cos(angle))), RADIUS + APART)
        val met = intersect(first, second, Tolerance.DEFAULT) as SurfaceIntersection.Curves
        return met.curves.map { it as IntersectionCurve }
    }

    @Test
    fun aLoopAlongNearlyParallelCylindersIsTracedInPiecesItsOwnBendAllows() {
        val loops = loops(TILT)
        assertEquals(2, loops.size)
        loops.forEach { loop ->
            loop.trace.points.forEach { p ->
                assertTrue(abs(loop.first.signedDistance(p)) <= Tolerance.DEFAULT.linear, "$p off the first cylinder")
                assertTrue(abs(loop.second.signedDistance(p)) <= Tolerance.DEFAULT.linear, "$p off the second cylinder")
            }
            // Bounding its bend by the cylinders' own, one over the radius over the crossing's sine, took 1,059,666 knots.
            assertTrue(loop.trace.points.size <= MOST_KNOTS, "${loop.trace.points.size} knots on a loop")
        }
    }

    @Test
    fun aTenthOfTheTiltLengthensTheLoopsAHundredTimesButTheirKnotsFarLess() {
        val (wide, narrow) = loops(TILT * TEN).first().trace.points.size to loops(TILT).first().trace.points.size
        // Bounded by the cylinders' own bend, the knots grew as the length did: 129,844 to 1,059,666.
        assertTrue(narrow <= wide * TEN / 2, "$narrow knots at a tenth of the tilt, $wide before")
    }

    private companion object {
        const val RADIUS = 5.0
        const val APART = 0.01
        const val TILT = 1e-4
        const val TEN = 10
        const val MOST_KNOTS = 10_000
    }
}
