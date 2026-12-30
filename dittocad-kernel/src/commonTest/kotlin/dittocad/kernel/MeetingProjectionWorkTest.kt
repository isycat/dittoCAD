package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.OnSheets
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Counted evaluation checks for [Meeting.projectionOnSheets]: converging over an [OffsetSurface]'s parameters reuses
 * the point already framed in the stopping test instead of calling `OffsetSurface.point` again, and projecting between
 * a [Ruled] surface and a [Plane] evaluates the ruled normal once per step rather than twice.
 */
class MeetingProjectionWorkTest {
    private fun waveOffset(spans: Int): OffsetSurface {
        val uKnots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() / spans } + List(4) { 1.0 }
        val vKnots = listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0)
        val rows = uKnots.size - 4
        val cols = vKnots.size - 4
        val net = List(rows) { i ->
            val x = i.toDouble() * 4.0 / (rows - 1)
            List(cols) { j ->
                val y = j.toDouble() * 2.0 / (cols - 1)
                Vec3(x, y, 0.25 * sin(x * 1.2) * cos(y * 0.9))
            }
        }
        return OffsetSurface(BSplineSurface(3, 3, uKnots, vKnots, net), 0.3)
    }

    @Test
    fun overParametersDoesNotReevaluateOffsetSurfaceAndStaysBoundedAcross10And1000Spans() {
        val small = waveOffset(spans = 10)
        val large = waveOffset(spans = 1_000)
        fun projectCount(offset: OffsetSurface): Long {
            val startUv = Vec2(0.45, 0.45)
            val targetUv = Vec2(0.47, 0.47)
            val target = offset.point(targetUv)
            val cut = Plane(Frame.fromZ(target, Vec3(0.0, 0.0, 1.0)))
            val meeting = Meeting(cut, offset)
            val beside = OnSheets(offset.point(startUv), null, startUv)
            val before = offset.base.evaluations
            val found = assertNotNull(meeting.projectionOnSheets(target, Vec3(1.0, 0.0, 0.0), beside))
            val evals = offset.base.evaluations - before
            assertTrue(abs(cut.signedDistance(found.point)) < 1e-8)
            assertTrue(abs(offset.signedDistance(found.point)) < 1e-8)
            return evals
        }

        val smallEvals = projectCount(small)
        val largeEvals = projectCount(large)
        assertTrue(
            largeEvals <= smallEvals + 4L,
            "projection base evaluations must stay bounded across 10 ($smallEvals) vs 1,000 ($largeEvals) spans",
        )
        assertTrue(smallEvals <= 10L, "expected at most 10 base evaluations per projection, got $smallEvals")

        // Non-splined ruled x plane projection settles accurately.
        val cut = Plane(Frame.fromZ(Vec3(0.0, 0.0, 0.3), Vec3(0.0, 0.0, 1.0)))
        val ruled = Ruled(Line(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 0.0, 0.0)), Line(Vec3(0.0, 1.0, 1.0), Vec3(1.0, 0.0, 0.0)))
        val at = Vec3(2.0, 0.2, 0.2)
        val ruledHit = assertNotNull(Meeting(ruled, cut).projectionOnSheets(at, Vec3(1.0, 0.0, 0.0), OnSheets(at)))
        assertTrue(abs(cut.signedDistance(ruledHit.point)) < 1e-10)
        assertTrue(abs(ruled.signedDistance(ruledHit.point)) < 1e-10)
    }
}
