package dittocad.kernel

import dittocad.kernel.boolean.follows
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.splineNearestSought
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FittedTrimTest {
    private val precision = Tolerance.DEFAULT.linear

    private fun crossing(count: Int): IntersectionCurve {
        val trace = Trace(List(count + 1) { Vec3.X * it.toDouble() }, List(count + 1) { Vec3.X }, false, List(count) { 0.0 })
        return IntersectionCurve(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), trace)
    }

    private fun edge(points: List<Vec3>): Edge {
        val knots = listOf(0.0) + points.indices.map { it.toDouble() / points.lastIndex } + listOf(1.0)
        return Edge(BSplineCurve(1, knots, points), 0.0, 1.0, Vertex(points.first()), Vertex(points.last()))
    }

    @Test
    fun theTrimCanLeaveTheTraceBetweenItsEndsAndMiddle() {
        val trim = edge(listOf(Vec3.ZERO, Vec3(0.25, 0.05, 0.0), Vec3.X * 0.5, Vec3.X * 0.75, Vec3.X))
        assertFalse(crossing(1).follows(trim, 0.0..1.0, 0.01, precision))
    }

    @Test
    fun checkingAShortCrossingCostsTheSameOnALongerTrace() {
        fun searches(count: Int): Long {
            val curve = crossing(count)
            val trim = edge(listOf(Vec3(1.0, 0.001, 0.0), Vec3(2.0, 0.001, 0.0), Vec3(3.0, 0.1, 0.0)))
            val before = splineNearestSought
            assertTrue(curve.follows(trim, 1.0..2.0, 0.01, precision))
            return splineNearestSought - before
        }
        val small = searches(10)
        assertTrue(small > 0)
        assertEquals(small, searches(1000))
    }
}
