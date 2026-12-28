package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SplineQuadricWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.splineQuadricBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SplineCornerTraceTest {
    private val box = Aabb(Vec3(0.8, -0.25, -0.9), Vec3(1.2, 0.25, 0.9))
    private val pin = Cylinder(Frame.WORLD, 1.0)

    private fun sheet(count: Int, shift: Double): BSplineSurface {
        val along = (-count / 2..count / 2).map(Int::toDouble)
        val knots = listOf(along.first()) + along + along.last()
        val net = listOf(-1.0, 0.0, 1.0).map { u ->
            along.map { v -> Vec3(1.0 + shift + (u - v) / 4, u / 4, v) }
        }
        return BSplineSurface(1, 1, listOf(0.0, 0.0, 1.0, 2.0, 2.0), knots, net)
    }

    private fun crossing(count: Int, shift: Double): Pair<Long, Long> {
        val wall = sheet(count, shift)
        val pieces = TracingWork.pieces
        val knots = SplineQuadricWork.knots
        val found = assertNotNull(splineQuadricBranches(wall, pin, box, 0.0))
        val work = (TracingWork.pieces - pieces) to (SplineQuadricWork.knots - knots)
        val points = (found.curves.single() as IntersectionCurve).trace.points
        val precision = Tolerance.DEFAULT.linear
        assertTrue(points.minOf { it.z } < -0.5 && points.maxOf { it.z } > 0.5)
        assertTrue(points.any { it.distanceTo(Vec3.X) <= precision })
        points.forEach { p ->
            assertTrue(abs(pin.signedDistance(p)) <= precision)
            assertNear(1.0 + shift + p.y - p.z / 4, p.x)
        }
        return work
    }

    @Test
    fun aCrossingAtFourSpanCornersStaysOneBranch() {
        for (shift in listOf(0.0, 1.0.ulp, -1.0.ulp)) {
            val small = crossing(10, shift)
            assertTrue(small.first > 0 && small.second > 0)
            assertEquals(small, crossing(1000, shift))
        }
    }

    @Test
    fun aShortArcBetweenTwoDifferentSidesKeepsBothEnds() {
        for (shift in listOf(1e-10, -1e-10)) {
            assertEquals(crossing(10, shift), crossing(1000, shift))
        }
    }
}
