package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.CurveContact
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.halvings
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Parameter halving in [halvings] and [curveSurfaceContact] stops once a span shrinks to adjacent representable
 * doubles instead of looping on the same unsplit interval until the span cap aborts the search.
 */
class CurveContactHalvingWorkTest {
    /** A V-shaped B-spline valley whose nearest-point foot jumps across x = 0 from one flank to the other. */
    private fun valleyCarrier(): BSplineSurface {
        val knotsU = listOf(0.0, 0.0, 0.5, 1.0, 1.0)
        val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
        val net = listOf(
            listOf(Vec3(-1.0, -1.0, 1.0), Vec3(-1.0, 1.0, 1.0)),
            listOf(Vec3(0.0, -1.0, 0.0), Vec3(0.0, 1.0, 0.0)),
            listOf(Vec3(1.0, -1.0, 1.0), Vec3(1.0, 1.0, 1.0)),
        )
        return BSplineSurface(1, 1, knotsU, knotsV, net)
    }

    private fun flatSpline(spans: Int, z: Double): BSplineSurface {
        val knotsU = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val knotsV = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val uControls = spans + 3
        val net = List(uControls) { i ->
            val x = -1.0 + i * 0.5
            (0..3).map { j -> Vec3(x, (j - 1.5), z) }
        }
        return BSplineSurface(3, 3, knotsU, knotsV, net)
    }

    @Test
    fun halvingsStopsAtAdjacentRepresentableDoubles() {
        var calls = 0
        val out = halvings(START_T, END_T) { a, b ->
            calls++
            if (a < JUMP_T && b > JUMP_T) null else emptyList<Int>()
        }
        assertEquals(emptyList(), out)
        assertTrue(calls <= MAX_HALVING_CALLS, "halving to adjacent doubles must finish in O(log(1/ulp)), took $calls")
    }

    @Test
    fun contactCurveAcrossAFootJumpFinishesInBoundedBendSearches() {
        fun measured(spans: Int): Long {
            val spine = Line(Vec3(0.0, 0.0, SPINE_Z), Vec3.X)
            val contact = ContactCurve(spine, valleyCarrier())
            val target = flatSpline(spans, TARGET_Z)
            val before = TracingWork.bendSearches
            val found = curveSurfaceContact(contact, -SEARCH_HALF, SEARCH_HALF, target, Tolerance.DEFAULT)
            val searches = TracingWork.bendSearches - before
            assertEquals(CurveContact.NONE, found)
            assertTrue(searches <= MAX_BEND_SEARCHES, "certified contact across foot jump took $searches bend searches")
            return searches
        }
        assertEquals(measured(SMALL_SPANS), measured(LARGE_SPANS))
    }

    private companion object {
        const val START_T = 0.0
        const val END_T = 1.0
        const val JUMP_T = 0.3
        const val SPINE_Z = 0.5
        const val SEARCH_HALF = 0.2
        const val TARGET_Z = 0.249995
        const val MAX_HALVING_CALLS = 200
        const val MAX_BEND_SEARCHES = 500L
        const val SMALL_SPANS = 10
        const val LARGE_SPANS = 1_000
    }
}
