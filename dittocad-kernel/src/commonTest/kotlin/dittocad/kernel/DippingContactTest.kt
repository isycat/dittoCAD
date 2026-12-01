package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A curve that dips into a surface by less than the tolerance, but by far more than an extreme of its distance is found
 * to, crosses it twice: in, and out again a tenth of a millimetre on. The faces either side of it meet the surface along
 * curves that cross it at both places, and its splits must lie where those curves do. A drive dog pin's seam, its wall
 * pulled out 0.05 mm, dipped a micron into its disk's bottom round, a file's tolerance of 1.4 microns: the two crossings
 * were met at one touch between them, and the cuts across the seam had nowhere to end. Pulled 0.048 mm, the seam
 * crossed the round at six degrees, and was met at a knot of the search a third of a micron under the round, three
 * microns short of the crossing where the cut along the round ended.
 */
class DippingContactTest {
    private val tolerance = Tolerance(linear = TOLERANCE)

    /** A wall of radius 1 about z, and a circle of [BEND] in the plane y = 0 that dips [dip] into it at x = 1. */
    private fun crossings(dip: Double): List<Vec3> {
        val wall = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 1.0)
        val circle = Circle(Frame(Vec3(1.0 - dip + BEND, 0.0, 0.0), Vec3.X * -1.0, Vec3.Z), BEND)
        return curveSurfaceContact(circle, -PI / 2.0, PI / 2.0, wall, tolerance).parameters.map(circle::point).onEach {
            assertTrue(abs(wall.signedDistance(it)) <= 1e-12, "a crossing lies on the wall: $it")
        }
    }

    @Test
    fun aCurveDippingIntoASurfaceWithinItsToleranceCrossesItTwice() {
        val dip = TOLERANCE * 0.3
        val found = crossings(dip)
        assertEquals(2, found.size, "crossings found: $found")
        // In and out where the circle's bend takes it the dip from its deepest point.
        val half = sqrt(dip * (2.0 * BEND - dip))
        found.map { it.z }.sorted().zip(listOf(-half, half)).forEach { (z, expected) -> assertEquals(expected, z, 1e-9, "in or out at $z") }
    }

    private companion object {
        const val TOLERANCE = 1.4e-3
        const val BEND = 4.0
    }
}
