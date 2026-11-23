package dittocad.kernel

import dittocad.kernel.construct.meetingSteps
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Steps towards where a B-spline wall, a cylinder written as one, meets a plane: they come to the line where both
 * meet, and once a step lands on the wall the next is searched for from where the last stood, not over the whole wall.
 * Each corner of a face moved takes these steps, and each step searched the whole wall again.
 */
class MeetingStepsWorkTest {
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
