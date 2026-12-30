package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.curvature
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.curvatureNear
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * [BSplineCurve.curvatureNear] bounds curvature only over knot spans whose hulls come within reach of the query point
 * (returning infinite near a sharp crease), and [Pipe.clearOf] prunes cells far from a B-spline spine via the same
 * span hull tree so `Plane x Pipe(BSplineCurve)` traces in bounded cells without scaling with unrelated spans.
 */
class BSplinePipeCurvatureWorkTest {
    private fun multiSpanCurve(spans: Int): BSplineCurve {
        val knots = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val controls = List(spans + 3) { i ->
            val x = i * SPAN_STEP
            val y = if (i < 4) ARC_Y * sin(i * 0.6) else 0.0
            Vec3(x, y, 0.0)
        }
        return BSplineCurve(3, knots, controls)
    }

    private fun creasedCurve(): BSplineCurve {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0)
        val controls = listOf(
            Vec3(0.0, 0.0, 0.0),
            Vec3(1.0, 0.0, 0.0),
            Vec3(2.0, 0.0, 0.0),
            Vec3(3.0, 0.0, 0.0),
            Vec3(3.0, 1.0, 0.0),
            Vec3(3.0, 2.0, 0.0),
            Vec3(3.0, 3.0, 0.0),
        )
        return BSplineCurve(3, knots, controls)
    }

    @Test
    fun curvatureNearIsProvenAndInfiniteOnlyNearACrease() {
        val smooth = multiSpanCurve(SMALL_SPANS)
        repeat(SAMPLES) { k ->
            val t = k * SMALL_SPANS.toDouble() / SAMPLES
            val p = smooth.point(t)
            val bound = smooth.curvatureNear(p, QUERY_REACH)
            val actual = smooth.curvature(t).length
            assertTrue(bound.isFinite(), "smooth B-spline curve must have a finite local curvature bound: $bound")
            assertTrue(bound >= actual * (1.0 - ROUND_TOL), "bound $bound under true curvature $actual at t=$t")
        }

        val creased = creasedCurve()
        val corner = creased.point(1.0)
        assertTrue(creased.curvatureNear(corner, QUERY_REACH).isInfinite(), "crease corner must stay unbounded")
        val away = creased.point(0.25)
        assertTrue(creased.curvatureNear(away, QUERY_REACH).isFinite(), "smooth span away from crease must stay finite")
    }

    @Test
    fun planePipeTraceAndClearanceWorkStayConstantFromTenToThousandSpans() {
        fun measured(spans: Int): Pair<Long, Long> {
            val spine = multiSpanCurve(spans)
            val pipe = Pipe(spine, PIPE_RADIUS, Plane(Frame.WORLD), 0.0)
            val at = spine.point(0.5)
            val cutPlane = Plane(Frame(at, Vec3.Y, Vec3.Z))
            val region = Aabb(at - Vec3(REGION_HALF, REGION_HALF, REGION_HALF), at + Vec3(REGION_HALF, REGION_HALF, REGION_HALF))
            assertTrue(pipe.clearOf(at + Vec3(0.0, FAR_OFFSET, 0.0), QUERY_REACH), "distant ball must be pruned via span tree")
            assertFalse(pipe.clearOf(at, QUERY_REACH), "ball on spine must not be pruned")
            assertTrue(pipe.curvatureBound(at, QUERY_REACH).isFinite(), "pipe on smooth B-spline must have finite curvature bound")

            val controlsBefore = SplineWork.bendControls
            val cellsBefore = TracingWork.cells
            val result = assertIs<SurfaceIntersection.Curves>(
                intersect(Meet(cutPlane, pipe, Tolerance.DEFAULT, region, null), null) { true },
            )
            val cells = TracingWork.cells - cellsBefore
            val controls = SplineWork.bendControls - controlsBefore
            assertTrue(result.curves.isNotEmpty(), "plane cutting pipe must produce section curve")
            assertTrue(cells < MAX_CELLS, "plane x BSpline Pipe trace took $cells cells")
            val sample = result.curves.first().point(0.0)
            assertTrue(abs(cutPlane.signedDistance(sample)) <= Tolerance.DEFAULT.linear * 10.0)
            assertTrue(abs(pipe.signedDistance(sample)) <= Tolerance.DEFAULT.linear * 10.0)
            return controls to cells
        }
        assertEquals(measured(SMALL_SPANS), measured(LARGE_SPANS), "work must stay constant from 10 to 1,000 spans")
    }

    private companion object {
        const val SPAN_STEP = 4.0
        const val ARC_Y = 0.6
        const val PIPE_RADIUS = 0.5
        const val QUERY_REACH = 0.2
        const val FAR_OFFSET = 5.0
        const val REGION_HALF = 1.5
        const val SAMPLES = 40
        const val ROUND_TOL = 1e-9
        const val MAX_CELLS = 5_000L
        const val SMALL_SPANS = 10
        const val LARGE_SPANS = 1_000
    }
}
