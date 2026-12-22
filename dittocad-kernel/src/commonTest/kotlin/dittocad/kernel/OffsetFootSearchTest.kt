package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A point on a wall set off from a spline finds its parameters from the nearest of the base's spread, moved by the
 * offset, and steps: where they settle on the point, the base is not searched whole as well. Each point asked of a
 * cup's offset walls searched its base whole besides.
 */
class OffsetFootSearchTest {
    /** A gently waved patch of whole numbers, [PIECES] pieces each way. */
    private fun wall(): BSplineSurface = (0 until PIECES + 3).let { along ->
        val net = along.map { i -> along.map { j -> Vec3(i * 2.0, j * 2.0, ((i * 7 + j * 3) % 5 - 2) / 4.0) } }
        BSplineSurface(3, 3, cubicKnots(PIECES), cubicKnots(PIECES), net)
    }

    @Test
    fun aPointOnTheOffsetSearchesItsBaseWholeNever() {
        val base = wall()
        val offset = OffsetSurface(base, OFFSET)
        val points = (1..POINTS).map { k -> offset.point(Vec2(0.13 + 0.07 * k, 0.21 + 0.05 * k)) }
        val before = base.searches
        points.forEach { p -> assertTrue(offset.point(offset.parameters(p)).distanceTo(p) <= ON, "$p found on the offset") }
        val searched = base.searches - before
        // Each point searched its base whole once before.
        assertTrue(searched <= 0L, "$searched whole searches of the base for $POINTS points on the offset")
    }

    /**
     * A foot's steps stop once one moves the point by no more than rounding: carried on, they turned the last digits
     * over until all the steps allowed were spent, for most points asked of a cup's offset walls.
     */
    @Test
    fun aFootsStepsStopOnceSettled() {
        val offset = OffsetSurface(wall(), OFFSET)
        val points = (1..POINTS).map { k -> offset.point(Vec2(0.13 + 0.07 * k, 0.21 + 0.05 * k)) + Vec3(0.0, 0.0, 1e-6 * k) }
        offset.parameters(points.first())
        val before = offset.steps
        points.drop(1).forEach { offset.parameters(it) }
        val stepped = offset.steps - before
        // 404 when the steps ran on until none moved the point at all.
        assertTrue(stepped <= MOST_STEPS, "$stepped steps for ${POINTS - 1} feet")
    }

    /** A point off the offset takes the steps from the seed once: they were taken again beside those from the base's nearest. */
    @Test
    fun aPointOffTheOffsetStepsFromItsSeedOnce() {
        val offset = OffsetSurface(wall(), OFFSET)
        val points = (1..POINTS).map { k -> Vec2(0.13 + 0.07 * k, 0.21 + 0.05 * k).let { offset.point(it) + offset.normal(it) * OFF } }
        offset.parameters(points.first())
        val before = offset.steps
        points.drop(1).forEach { p ->
            val foot = offset.point(offset.parameters(p))
            assertTrue(abs(foot.distanceTo(p) - OFF) <= ON, "$p found its foot on the offset")
        }
        val stepped = offset.steps - before
        assertTrue(stepped <= MOST_OFF_STEPS, "$stepped steps for ${POINTS - 1} points off the offset")
    }

    @Test
    fun aSkewBorderFindsTheSameFootFromEitherEnd() {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val ends = listOf(0.0, 2.0)
        for (swap in listOf(false, true)) {
            val net = ends.map { a ->
                ends.map { b -> Vec3(if (swap) b - a else a - b, if (swap) a else b, a * b) }
            }
            val wall = OffsetSurface(BSplineSurface(1, 1, knots, knots, net), 0.0)
            fun onSide(t: Double) = if (swap) Vec2(0.0, t) else Vec2(t, 0.0)
            val foot = wall.point(onSide(0.5))
            val past = foot + Vec3(1.8, -1.8, -1.8)
            for (start in listOf(0.0, 0.4, 0.6, 1.0)) {
                val uv = wall.followed(past, onSide(start))
                assertTrue(wall.point(uv).distanceTo(foot) <= ON, "foot from $start at $uv")
            }
            assertTrue(abs(wall.signedDistance(past)) <= ON)
        }
    }

    @Test
    fun followingOneBorderSkipsUnrelatedSpans() {
        fun steps(spans: Int): Long {
            val ends = (0..spans).map(Int::toDouble)
            val along = listOf(ends.first()) + ends + ends.last()
            val across = listOf(0.0, 0.0, 1.0, 1.0)
            val net = ends.map { u -> listOf(Vec3(u, 0.0, 0.0), Vec3(u - 1.0, 1.0, u)) }
            val base = BSplineSurface(1, 1, along, across, net)
            val wall = OffsetSurface(base, 0.0)
            val foot = wall.point(Vec2(0.5, 0.0))
            val uv = wall.followed(foot + Vec3(1.0, -1.0, -0.5), Vec2(0.4, 0.0))
            assertTrue(wall.point(uv).distanceTo(foot) <= ON)
            assertEquals(0L, base.searches)
            return wall.steps
        }
        assertEquals(steps(10), steps(1_000))
    }

    private companion object {
        /** 216 when the steps from the seed were taken again. */
        const val MOST_OFF_STEPS = 117L
        const val OFF = 0.3
        const val MOST_STEPS = 113L
        const val PIECES = 6
        const val POINTS = 8
        const val OFFSET = 0.5
        const val ON = 1e-7
    }
}
