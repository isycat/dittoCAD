package dittocad.kernel

import dittocad.kernel.geometry.SurfaceBends
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A spline's bends, read more finely where its spread is wider than its sharpest bend, are read at a bounded number of
 * points however many samples it has: read sixteen times as finely each way, a file's spline of a few hundred samples
 * each way made tens of millions of points, and a clash search of the whole assembly ran out of memory (MiniSB).
 */
class SurfaceBendsSizeTest {
    @Test
    fun aSplinesBendsAreReadAtABoundedNumberOfPoints() {
        val samples = List(SAMPLES) { it.toDouble() }
        var read = 0L
        val bends = SurfaceBends.read(samples, samples, { uv: Vec2 ->
            read++
            // One sharp corner in the middle of a wide, flat spread.
            val sharp = uv.x in CORNER && uv.y in CORNER
            SurfaceBends.Bend(Vec3(uv.x, uv.y, 0.0), if (sharp) SHARP else 0.0, closing = false)
        }) { 0.0 }
        assertTrue(read <= SAMPLES * SAMPLES + MOST_READ, "bends read at $read points")
        // Where the corner is, the bound still holds it.
        assertTrue(bends.bound(Vec3(SAMPLES / 2.0, SAMPLES / 2.0, 0.0), 1.0) >= SHARP, "the corner's bend is still bound")
    }

    private companion object {
        const val SAMPLES = 60
        const val SHARP = 100.0
        val CORNER = 29.5..30.5
        const val MOST_READ = 65_536L
    }
}
