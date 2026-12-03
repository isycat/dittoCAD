package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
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
