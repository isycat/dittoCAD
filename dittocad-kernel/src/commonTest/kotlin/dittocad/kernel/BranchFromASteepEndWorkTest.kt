package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.branchFromSteepEnd
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.nearest
import dittocad.kernel.geometry.offCurve
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A fillet's tube bent round a ring, cut by a plane that all but touches it on the inside of its bend: two branches run
 * past each other there, near level with the tube, and part steeply to either side. Which of the two an edge's corners
 * lie on is told from the corners, with no search of a region that holds the place the branches all but cross.
 */
class BranchFromASteepEndWorkTest {
    private val upright = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), UPRIGHT)
    private val ball = Sphere(Frame(Vec3(UPRIGHT, 0.0, 0.0), Vec3.X, Vec3.Y), BALL)
    private val loop = assertIs<SurfaceIntersection.Curves>(intersect(upright, ball, Tolerance.DEFAULT)).curves
        .filterIsInstance<IntersectionCurve>().first()
    private val tube = Pipe(loop, TUBE, upright, 0.0)
    private val plane = Plane(Frame(Vec3(UPRIGHT, 0.0, LEVEL), Vec3.X, Vec3.Y))
    private val meeting = Meeting(plane, tube)
    private val region = Aabb(Vec3(UPRIGHT - 1.0, -1.0, LEVEL - 1.0), Vec3(UPRIGHT + 1.0, 1.0, LEVEL + 1.0))

    /** The point of the curve nearest one [aside] of the tube's middle and [along] it. */
    private fun at(aside: Double, along: Double): Vec3 = assertNotNull(meeting.nearest(Vec3(UPRIGHT + aside, along, LEVEL)))

    private val shallow = at(ASIDE, 0.0)
    private val across = at(-ASIDE, 0.0)
    private val steep = at(STEEP, 1.0)

    @Test
    fun theBranchBetweenTheCornersIsFollowedWithNoSearch() {
        val before = TracingWork.cells
        listOf(steep to shallow, shallow to steep).forEach { ends ->
            val curve = assertNotNull(branchFromSteepEnd(plane, tube, Tolerance.DEFAULT, region, ends)).single()
            ends.toList().forEach { assertTrue(curve.point(curve.parameter(it)).distanceTo(it) <= Tolerance.DEFAULT.linear, "misses $it") }
        }
        assertEquals(0L, TracingWork.cells - before, "cells looked at")
    }

    @Test
    fun noneJoinsCornersOnTheTwoBranches() {
        val before = TracingWork.cells
        assertEquals(emptyList(), branchFromSteepEnd(plane, tube, Tolerance.DEFAULT, region, steep to across))
        assertEquals(0L, TracingWork.cells - before, "cells looked at")
    }

    @Test
    fun nothingIsSaidOfTwoSteepOrTwoShallowCorners() {
        assertNull(branchFromSteepEnd(plane, tube, Tolerance.DEFAULT, region, steep to at(STEEP, -1.0)))
        assertNull(branchFromSteepEnd(plane, tube, Tolerance.DEFAULT, region, shallow to across))
    }

    @Test
    fun aCornerALittleOffTheTubeLiesFarOffTheCurve() {
        val corner = shallow + Vec3.X * OFF
        assertTrue(abs(tube.signedDistance(corner)) < OFF / 10.0, "the corner lies ${tube.signedDistance(corner)} off the tube")
        assertEquals(OFF, assertNotNull(meeting.offCurve(corner)), OFF / 10.0)
    }

    private companion object {
        const val UPRIGHT = 6.0
        const val BALL = 2.0
        const val TUBE = 0.5

        /** A hair above the inside of the tube's bend, which is at 1.5. */
        const val LEVEL = 1.5001
        const val ASIDE = 0.01
        const val STEEP = 0.4
        const val OFF = 1e-3
    }
}
