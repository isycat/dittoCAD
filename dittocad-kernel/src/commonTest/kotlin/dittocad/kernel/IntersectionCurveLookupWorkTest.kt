package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [IntersectionCurve] resolves sequential piece lookups in O(1) via its last-piece hint, checks knot hits directly from
 * the piece ends, skips piece lookup on cached point reads, and caches pruned [IntersectionCurve.outermost] queries.
 */
class IntersectionCurveLookupWorkTest {
    private fun circleCurve(pieces: Int): IntersectionCurve {
        val cylinder = Cylinder(Frame.WORLD, RADIUS)
        val plane = Plane(Frame.WORLD)
        val points = List(pieces) { i ->
            val a = 2.0 * PI * i / pieces
            Vec3(RADIUS * cos(a), RADIUS * sin(a), 0.0)
        }
        val tangents = List(pieces) { i ->
            val a = 2.0 * PI * i / pieces
            Vec3(-sin(a), cos(a), 0.0)
        }
        val trace = Trace(points, tangents, closed = true, curvatures = List(pieces) { 1.0 / RADIUS })
        return IntersectionCurve(cylinder, plane, trace)
    }

    @Test
    fun sequentialPieceEvaluationAndCachedOutermostStayBoundedFromTenToThousandPieces() {
        fun sequentialSearches(pieces: Int): Long {
            val curve = circleCurve(pieces)
            val total = curve.trace.lengths.last()
            val before = TraceWork.pieceSearches
            val samples = pieces * 2
            for (i in 0 until samples) {
                val t = total * (i + 0.5) / samples
                val d = curve.derivative(t)
                val p = curve.point(t)
                assertTrue(p.length > 0.0 && d.length > 0.0)
            }
            return TraceWork.pieceSearches - before
        }

        assertEquals(0L, sequentialSearches(SMALL_PIECES), "sequential walk over 10 pieces needs zero binary searches")
        assertEquals(0L, sequentialSearches(LARGE_PIECES), "sequential walk over 1,000 pieces needs zero binary searches")

        val curve = circleCurve(MEDIUM_PIECES)
        val total = curve.trace.lengths.last()
        val spanStart = total * 0.1
        val spanEnd = total * 0.7
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        val first = curve.outermost(axes, spanStart, spanEnd)
        val pointsBefore = TracingWork.curvePoints
        val second = curve.outermost(axes, spanStart, spanEnd)
        assertEquals(first, second, "cached outermost result must match")
        assertEquals(0L, TracingWork.curvePoints - pointsBefore, "repeated outermost query must not re-evaluate curve points")
    }

    private companion object {
        const val RADIUS = 5.0
        const val SMALL_PIECES = 10
        const val MEDIUM_PIECES = 64
        const val LARGE_PIECES = 1_000
    }
}
