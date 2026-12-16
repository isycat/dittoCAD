package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.TubeSeam
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val ROUND = 1.0
private const val CORNER = 5.0
private const val OTHER_CORNER = 3.0
private const val REGION = 12.0
private const val SAMPLES = 32

/**
 * Two rounds of one radius that run on into each other, a straight fillet's cylinder into the torus of the corner it
 * turns, or one corner's torus into the next, meet in closed form with no cell searched: the circle about where their
 * spines touch, along which the two touch, and one loop through that circle's top and bottom. A search of cells refused
 * every such pair as too intricate, as a fillet's face beside them was run on past their seam to take a fillet off.
 */
class TubesRunningOnTest {
    private val region = Aabb(Vec3(-REGION, -REGION, -REGION), Vec3(REGION, REGION, REGION))

    private fun meeting(a: Surface, b: Surface): SurfaceIntersection.Curves {
        val before = TracingWork.cells
        val found = assertIs<SurfaceIntersection.Curves>(intersect(a, b, Tolerance.DEFAULT, region))
        assertEquals(0L, TracingWork.cells - before, "cells searched")
        found.curves.forEach { curve ->
            val span = curve.period ?: 1.0
            (0..SAMPLES).map { curve.point(span * it / SAMPLES) }.forEach { p ->
                val off = maxOf(abs(a.signedDistance(p)), abs(b.signedDistance(p)))
                assertTrue(off <= 1e-9, "a point at $p of a ${curve::class.simpleName} lies $off off a surface")
            }
        }
        return found
    }

    private fun assertLoopAndCircle(found: SurfaceIntersection.Curves, touch: Vec3, up: Vec3) {
        val circle = assertIs<Circle>(found.touching.single())
        assertTrue(circle.frame.origin.distanceTo(touch) <= 1e-12 && abs(circle.radius - ROUND) <= 1e-12, "the circle the two touch along")
        val seams = found.curves.filterIsInstance<TubeSeam>()
        assertEquals(4, seams.size, "a loop in four quarters")
        assertEquals(5, found.curves.size)
        listOf(touch + up * ROUND, touch - up * ROUND).forEach { top ->
            assertTrue(found.crossings.any { it.distanceTo(top) <= 1e-12 }, "the loop crosses the circle at $top")
            assertEquals(2, seams.count { it.point(0.0).distanceTo(top) <= 1e-9 }, "two quarters leave $top")
        }
    }

    @Test
    fun aStraightFilletMeetsTheCornerRoundItRunsOnIntoInClosedForm() {
        val straight = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X), ROUND)
        val corner = Torus(Frame(Vec3(0.0, CORNER, 0.0), Vec3.X, Vec3.Y), CORNER, ROUND)
        val found = meeting(straight, corner)
        assertLoopAndCircle(found, Vec3.ZERO, Vec3.Z)
        // In the plane the loop reaches where the line moved a radius towards the corner's centre meets its circle grown
        // a radius: y = 1, x = ±2√(Rr).
        val reach = 2 * sqrt(CORNER * ROUND)
        listOf(reach, -reach).forEach { x ->
            assertTrue(found.crossings.any { it.distanceTo(Vec3(x, ROUND, 0.0)) <= 1e-9 }, "the loop reaches the plane at x = $x")
        }
        assertEquals(found.curves.size, meeting(corner, straight).curves.size, "either order")
    }

    @Test
    fun twoCornerRoundsInTurnMeetInClosedForm() {
        val first = Torus(Frame(Vec3(0.0, CORNER, 0.0), Vec3.X, Vec3.Y), CORNER, ROUND)
        val turningBack = Torus(Frame(Vec3(0.0, -OTHER_CORNER, 0.0), Vec3.X, Vec3.Y), OTHER_CORNER, ROUND)
        assertLoopAndCircle(meeting(first, turningBack), Vec3.ZERO, Vec3.Z)
        val tighter = Torus(Frame(Vec3(0.0, OTHER_CORNER, 0.0), Vec3.X, Vec3.Y), OTHER_CORNER, ROUND)
        assertLoopAndCircle(meeting(first, tighter), Vec3.ZERO, Vec3.Z)
    }

    @Test
    fun aBallOnARoundsSpineTouchesItAlongOneCircle() {
        val corner = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), CORNER, ROUND)
        val ball = Sphere(Frame(Vec3(0.0, CORNER, 0.0), Vec3.X, Vec3.Y), ROUND)
        val found = meeting(ball, corner)
        val circle = assertIs<Circle>(found.curves.single())
        assertEquals(found.curves, found.touching)
        assertTrue(circle.frame.origin.distanceTo(Vec3(0.0, CORNER, 0.0)) <= 1e-12 && (circle.frame.z cross Vec3.X).length <= 1e-12)
    }
}
