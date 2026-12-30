package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OffsetRollbackTest {
    private val delta = Tolerance.DEFAULT.linear / 8

    private fun trough(spans: Int): BSplineSurface {
        val ends = (0..spans).map(Int::toDouble)
        val knots = listOf(ends.first()) + ends + ends.last()
        val net = ends.map { u -> listOf(0.0, 1.0).map { v -> Vec3(u, v, abs(u - 1.0)) } }
        return BSplineSurface(1, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net)
    }

    // The next step crosses the crease, then asks for a larger correction back towards the first side.
    private fun reads(spans: Int, side: Double): Long {
        val base = trough(spans)
        val wall = OffsetSurface(base, delta)
        val from = Vec2(1.0 + side * delta, 0.25)
        val p = Vec3(1.0 + side * delta / 2, from.y, -2 * delta)
        val before = base.evaluations
        val foot = wall.followed(p, from)
        assertEquals(from, foot)
        val after = base.evaluations
        val fresh = OffsetSurface(trough(spans), delta)
        assertEquals(fresh.point(from), wall.point(foot))
        assertEquals(fresh.normal(from), wall.normal(foot))
        assertEquals(fresh.derivatives(from), wall.derivatives(foot))
        assertEquals(after, base.evaluations)
        assertTrue(wall.normal(foot).x * side < 0.0)
        return after - before
    }

    private fun fromEachSide(spans: Int): Long {
        val base = trough(spans)
        val wall = OffsetSurface(base, delta)
        val fresh = OffsetSurface(trough(spans), delta)
        val before = base.evaluations
        for (u in listOf(0.25, 1.75)) {
            val start = Vec2(u, 0.25)
            for (v in listOf(0.5, 0.75)) {
                val foot = Vec2(u, v)
                val p = fresh.point(foot)
                assertEquals(foot, wall.followed(p, start))
                assertEquals(p, wall.point(foot))
                assertEquals(fresh.normal(foot), wall.normal(foot))
            }
        }
        return base.evaluations - before
    }

    @Test
    fun twoProjectionsFromEachKnotReadTheKnotOnceAndBothFeet() {
        val small = fromEachSide(10)
        assertEquals(6L, small)
        assertEquals(small, fromEachSide(1_000))
    }

    @Test
    fun theAcceptedPointAndNormalNeedNoNewEvaluationOnEitherSide() {
        for (side in listOf(-1.0, 1.0)) {
            val small = reads(10, side)
            assertEquals(2L, small)
            assertEquals(small, reads(1_000, side))
        }
    }
}
