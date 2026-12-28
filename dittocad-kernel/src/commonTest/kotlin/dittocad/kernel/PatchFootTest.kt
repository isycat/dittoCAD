package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class PatchFoot(val searches: Long, val points: List<Vec3>)

internal fun stripThroughWall(spans: Int, weighted: Boolean = false): PatchFoot {
    val knots = List(3) { 0.0 } + (1 until spans).map(Int::toDouble) + List(3) { spans.toDouble() }
    val net = List(spans + 2) { i ->
        val x = (knots[i + 1] + knots[i + 2]) / 2 - 5.0
        listOf(-2.0, 0.0, 2.0).map { y -> Vec3(x, y, 0.0) }
    }
    val weights = if (weighted) net.map { row -> row.map { 1.0 } } else null
    val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    val wall = OffsetSurface(BSplineSurface(2, 2, knots, quadratic, net, weights), 0.5)
    val crossing = listOf(-2.0, 2.0).map { x -> listOf(Vec3(x, 0.125, 0.0), Vec3(x, -0.125, 0.5), Vec3(x, 0.125, 1.0)) }
    val strip = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), quadratic, crossing)
    val region = Aabb(Vec3(-1.0, -0.25, 0.25), Vec3(1.0, 0.25, 0.75))
    val curve = tracedBranches(wall, strip, region).curves.single()
    val points = listOf(-0.75, 0.0, 0.75).map { x ->
        val expected = Vec3(x, 0.0, 0.5)
        curve.point(curve.parameter(expected)).also { assertTrue(it.distanceTo(expected) <= Tolerance.DEFAULT.linear) }
    }
    return PatchFoot(wall.base.searches, points)
}

class PatchFootTest {
    @Test
    fun theParentFootSparesSearchesRegardlessOfDistantSpans() {
        val counts = listOf(10, 1000).map { spans ->
            forgetLately()
            val plain = stripThroughWall(spans)
            forgetLately()
            val weighted = stripThroughWall(spans, weighted = true)
            assertTrue(plain.searches in 1L until weighted.searches, "${plain.searches} plain and ${weighted.searches} weighted")
            plain.points.zip(weighted.points).forEach { (a, b) -> assertTrue(a.distanceTo(b) <= Tolerance.DEFAULT.linear) }
            plain.searches
        }
        assertEquals(counts.first(), counts.last())
    }
}
