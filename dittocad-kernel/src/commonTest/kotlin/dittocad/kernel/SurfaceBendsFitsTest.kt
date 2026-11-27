package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec3
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Whether a spline's bend fits a step, asked of the pieces that could fail it, is what the bound itself says: near a
 * point its net closes to and clear of one, at every reach, for steps that fit and steps too long. A walk asks it a
 * dozen times a step, and takes the same steps as it did from the bound.
 */
class SurfaceBendsFitsTest {
    @Test
    fun whetherABendFitsIsWhatTheBoundSays() {
        val random = Random(11)
        // The side v = 0 closes to one point, as a cap's net does at its pole; the surface rises and falls across the rest.
        val net = List(SIZE) { i -> List(SIZE) { j -> if (j == 0) Vec3.ZERO else Vec3(i * 4.0, j * 4.0, random.nextDouble(-3.0, 3.0)) } }
        val knots = List(DEGREE + 1) { 0.0 } + List(SIZE - DEGREE - 1) { (it + 1.0) / (SIZE - DEGREE) } + List(DEGREE + 1) { 1.0 }
        val bends = BSplineSurface(DEGREE, DEGREE, knots, knots, net).bends
        repeat(2000) {
            val p = Vec3(random.nextDouble(-5.0, SIZE * 4 + 5.0), random.nextDouble(-5.0, SIZE * 4 + 5.0), random.nextDouble(-4.0, 4.0))
            val reach = random.nextDouble(0.01, SIZE * 4.0)
            val most = random.nextDouble(0.0, 4.0)
            val fits = { bend: Double -> reach * bend <= most * reach }
            assertEquals(fits(bends.bound(p, reach)), bends.fits(p, reach, fits), "at $p within $reach, at most $most")
        }
    }

    private companion object {
        const val SIZE = 8
        const val DEGREE = 3
    }
}
