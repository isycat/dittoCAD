package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StripCrossingTest {
    private val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val linear = listOf(0.0, 0.0, 1.0, 1.0)
    private val region = Aabb(Vec3(-1.0, -0.25, 0.25), Vec3(1.0, 0.25, 0.75))

    private fun wall(spans: Int): OffsetSurface {
        val knots = List(3) { 0.0 } + (1 until spans).map(Int::toDouble) + List(3) { spans.toDouble() }
        val net = List(spans + 2) { i ->
            val x = (knots[i + 1] + knots[i + 2]) / 2 - 5.0
            listOf(Vec3(x, -2.0, 0.5), Vec3(x, 0.0, -0.5), Vec3(x, 2.0, 0.5))
        }
        return OffsetSurface(BSplineSurface(2, 2, knots, quadratic, net), 0.5)
    }

    private fun crossing(spans: Int, wallFirst: Boolean): Long {
        val wall = wall(spans)
        val net = listOf(-2.0, 2.0).map { x -> listOf(Vec3(x, 0.0, 0.0), Vec3(x, 0.0, 1.0)) }
        val strip = BSplineSurface(1, 1, linear, linear, net)
        val before = TracingWork.cells
        val result = if (wallFirst) tracedBranches(wall, strip, region) else tracedBranches(strip, wall, region)
        val cells = TracingWork.cells - before
        val curve = result.curves.single()
        for (x in listOf(-0.75, 0.0, 0.75)) {
            val p = Vec3(x, 0.0, 0.5)
            assertTrue(curve.point(curve.parameter(p)).distanceTo(p) <= Tolerance.DEFAULT.linear)
        }
        return cells
    }

    @Test
    fun aStripAcrossAnOffsetSearchesTheSameCellsInEitherOrder() {
        val counts = listOf(10, 1000).flatMap { spans -> listOf(crossing(spans, true), crossing(spans, false)) }
        assertTrue(counts.first() > 0)
        assertEquals(1, counts.distinct().size, counts.toString())
    }
}
