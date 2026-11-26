package dittocad.kernel

import dittocad.kernel.geometry.SurfaceBends
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Whether a spline's bend fits a step, asked of the points that could fail it, is what the bound itself says: near a
 * point its net closes to and clear of one, at every reach, for steps that fit and steps too long. A walk asks it a
 * dozen times a step, and takes the same steps as it did from the bound.
 */
class SurfaceBendsFitsTest {
    @Test
    fun whetherABendFitsIsWhatTheBoundSays() {
        val random = Random(11)
        val samples = List(SAMPLES) { it.toDouble() }
        // The side v = 0 closes to one point, as a cap's net does at its pole; the bend rises and falls across the rest.
        val bends = SurfaceBends.read(samples, samples) { uv: Vec2 ->
            val closing = uv.y == 0.0
            val point = if (closing) Vec3.ZERO else Vec3(uv.x, uv.y, 0.0)
            SurfaceBends.Bend(point, 1.0 + sin(uv.x) * sin(uv.y * 0.7), closing)
        }
        val bendNear = { p: Vec3 -> 1.0 / (p.length + 1.0) }
        repeat(2000) {
            val p = Vec3(random.nextDouble(-5.0, SAMPLES + 5.0), random.nextDouble(-5.0, SAMPLES + 5.0), random.nextDouble(-2.0, 2.0))
            val reach = random.nextDouble(0.01, SAMPLES.toDouble())
            val most = random.nextDouble(0.0, 4.0)
            val fits = { bend: Double -> reach * bend <= most * reach }
            assertEquals(fits(bends.bound(p, reach, bendNear)), bends.fits(p, reach, bendNear, fits), "at $p within $reach, at most $most")
        }
    }

    private companion object {
        const val SAMPLES = 40
    }
}
