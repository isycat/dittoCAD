package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.framed
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Scalar framing on [OffsetSurface] writes point, u-derivative and v-derivative directly into a caller's buffer,
 * matching [OffsetSurface.point] and [OffsetSurface.derivatives] without extra base evaluations and independent of
 * unrelated spans on the base spline.
 */
class OffsetSurfaceFramedWorkTest {
    private fun wave(spans: Int): OffsetSurface {
        val uKnots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val vKnots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val rows = uKnots.size - 4
        val cols = vKnots.size - 4
        val net = List(rows) { i ->
            val x = i.toDouble() * 4.0 / (rows - 1)
            List(cols) { j ->
                val y = j.toDouble() * 2.0 / (cols - 1)
                Vec3(x, y, 0.15 * sin(x * 1.3) * cos(y * 1.1))
            }
        }
        return OffsetSurface(BSplineSurface(3, 3, uKnots, vKnots, net), 0.35)
    }

    @Test
    fun framedMatchesPointAndDerivativesAndStaysBoundedWithUnrelatedSpans() {
        val small = wave(spans = 10)
        val large = wave(spans = 1_000)
        val samples = listOf(
            Vec2(0.0, 0.0),
            Vec2(0.13, 0.27),
            Vec2(0.41, 0.63),
            Vec2(0.79, 0.88),
            Vec2(1.0, 1.0),
        )
        val buf = DoubleArray(Framed.SIZE)

        fun evalCountFor(offset: OffsetSurface): Long {
            val before = offset.base.evaluations
            samples.forEach { uv ->
                offset.framed(uv.x, uv.y, buf)
                val point = Vec3(buf[Framed.POINT], buf[Framed.POINT + 1], buf[Framed.POINT + 2])
                val du = Vec3(buf[Framed.ALONG_U], buf[Framed.ALONG_U + 1], buf[Framed.ALONG_U + 2])
                val dv = Vec3(buf[Framed.ALONG_V], buf[Framed.ALONG_V + 1], buf[Framed.ALONG_V + 2])
                assertEquals(offset.point(uv), point)
                val (wantDu, wantDv) = offset.derivatives(uv)
                assertEquals(wantDu, du)
                assertEquals(wantDv, dv)
            }
            return offset.base.evaluations - before
        }

        val smallEvals = evalCountFor(small)
        val largeEvals = evalCountFor(large)
        assertEquals(smallEvals, largeEvals, "base evaluations must not grow with unrelated spans: 10=$smallEvals vs 1000=$largeEvals")
        assertTrue(smallEvals > 0L)

        // Settling a foot from a perturbed parameter produces an accurate foot with bounded steps on both 10 and 1,000 spans.
        val probe = Vec2(0.43, 0.57)
        val targetSmall = small.point(probe) + small.normal(probe) * 0.2
        val targetLarge = large.point(probe) + large.normal(probe) * 0.2
        val start = Vec2(0.41, 0.55)
        val smallStepsBefore = small.steps
        val foundSmall = small.followed(targetSmall, start)
        val smallSteps = small.steps - smallStepsBefore
        val largeStepsBefore = large.steps
        val foundLarge = large.followed(targetLarge, start)
        val largeSteps = large.steps - largeStepsBefore
        assertTrue(small.point(foundSmall).distanceTo(small.point(probe)) < 1e-4)
        assertTrue(large.point(foundLarge).distanceTo(large.point(probe)) < 1e-4)
        assertTrue(
            largeSteps <= smallSteps + 2L,
            "offset settling steps must stay bounded with unrelated spans: 10=$smallSteps vs 1000=$largeSteps",
        )
    }
}
