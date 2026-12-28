package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalPatchTest {
    @Test
    fun aLocalCutKeepsOnlyTheRowsOfTheSpansItReaches() {
        for (alongRows in listOf(true, false)) {
            val slots = listOf(10, 1000).map { count -> cornerSlots(count, alongRows) }
            assertTrue(slots.first() > 0)
            assertEquals(slots.first(), slots.last())
        }
    }

    private fun cornerSlots(count: Int, alongRows: Boolean): Long {
        val knots = listOf(0.0) + (0..count).map(Int::toDouble) + count.toDouble()
        val net = (0..count).map { i ->
            listOf(Vec3(0.0, i.toDouble(), -1.0), Vec3(1.0, i.toDouble(), 0.0), Vec3(2.0, i.toDouble(), 2.0))
        }
        val across = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val sheet = if (alongRows) {
            BSplineSurface(1, 2, knots, across, net)
        } else {
            val rows = List(3) { i -> net.map { it[i] } }
            BSplineSurface(2, 1, across, knots, rows, rows.map { row -> row.map { 1.0 } })
        }
        val region = Aabb(Vec3(0.0, 4.0, -0.5), Vec3(2.0, 5.0, 0.5))
        val before = TracingWork.cornerSlots
        val curves = tracedBranches(Plane(Frame.WORLD), sheet, region, past = 0.0).curves
        val curve = assertIs<IntersectionCurve>(curves.single())
        val points = curve.trace.points
        assertTrue(points.minOf { it.y } <= 4.0 && points.maxOf { it.y } >= 5.0)
        for (p in points) {
            assertEquals(0.0, p.z, Tolerance.DEFAULT.linear)
            assertEquals(2.0 * (sqrt(2.0) - 1.0), p.x, Tolerance.DEFAULT.linear)
        }
        return TracingWork.cornerSlots - before
    }
}
