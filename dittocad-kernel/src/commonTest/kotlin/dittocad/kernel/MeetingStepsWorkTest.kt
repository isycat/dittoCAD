package dittocad.kernel

import dittocad.kernel.construct.leastSquares
import dittocad.kernel.construct.meetingSteps
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Steps towards where a B-spline wall, a cylinder written as one, meets a plane: they come to the line where both
 * meet, and once a step lands on the wall the next is searched for from where the last stood, not over the whole wall.
 * Each corner of a face moved takes these steps, and each step searched the whole wall again.
 */
class MeetingStepsWorkTest {
    private val corner = listOf(Vec3.X, Vec3.Y, Vec3.Z).map { Plane(Frame.fromZ(Vec3.ZERO, it)) }

    @Test
    fun aFixedCornerTakesOneStep() {
        val at = Vec3(-0.0, 0.0, 0.0)
        for (limit in listOf(10, 1_000)) {
            val before = TracingWork.gradients
            assertEquals(at, meetingSteps(corner, at, limit))
            assertEquals(corner.size.toLong(), TracingWork.gradients - before)
        }
        assertFailsWith<DroppedException> { whileStillWanted({ false }) { meetingSteps(corner, at, STEPS) } }
    }

    @Test
    fun aStepBelowResolutionStillMovesThePoint() {
        val at = Vec3.X * (Tolerance.DEFAULT.linear / 2)
        val once = meetingSteps(corner, at, 1)
        val twice = meetingSteps(corner, at, 2)
        assertTrue(twice.x < once.x && twice.x > 0.0)
    }

    @Test
    fun aSettledPointAndFootAgreeWithEveryStepTaken() {
        fun walls() = listOf(
            Cylinder(Frame.WORLD, RADIUS).written(Vec3(-RADIUS, 0.0, 0.0), 0.0, HEIGHT, outward = true),
            Plane(Frame.fromZ(Vec3.ZERO, Vec3(1.0, 1.0, 0.0).normalized())),
        )
        for (at in listOf(Vec3(OFF, -OFF, HEIGHT / 2), Vec3(RADIUS, 0.0, HEIGHT), Vec3(0.0, -RADIUS, 0.0))) {
            assertEquals(allSteps(walls(), at), meetingSteps(walls(), at, STEPS))
        }
        val infinite = Vec3(Double.POSITIVE_INFINITY, 0.0, 0.0)
        assertEquals(infinite, meetingSteps(corner, infinite, STEPS))
    }

    private fun allSteps(walls: List<Surface>, start: Vec3): Vec3 {
        val wall = walls.first() as BSplineSurface
        var foot: Vec2? = null
        return (1..STEPS).fold(start) { at, _ ->
            foot?.let { wall.parametersNear(at, it, Tolerance.DEFAULT.linear) }
            val step = leastSquares(walls.map { it.gradient(at) }, walls.map { it.signedDistance(at) })
            foot = wall.parameters(at)
            (at - step).takeIf { it.isFinite } ?: return at
        }
    }

    @Test
    fun stepsOnTheWallAreSearchedFromTheLast() {
        val wall = Cylinder(Frame.WORLD, RADIUS).written(Vec3(-RADIUS, 0.0, 0.0), 0.0, HEIGHT, outward = true)
        val across = Plane(Frame.fromZ(Vec3.ZERO, Vec3(1.0, 1.0, 0.0).normalized()))
        val before = wall.searches
        val met = meetingSteps(listOf(wall, across), Vec3(OFF, -OFF, HEIGHT / 2), STEPS)
        assertTrue(abs(wall.signedDistance(met)) <= 1e-9 && abs(across.signedDistance(met)) <= 1e-9, "on both at $met")
        val searches = wall.searches - before
        assertTrue(searches <= MOST_SEARCHES, "the wall searched whole $searches times over $STEPS steps")
    }

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val OFF = 8.0
        const val STEPS = 12

        /** The first step is searched whole; each after lands beside the last on the wall. */
        const val MOST_SEARCHES = 1
    }
}
