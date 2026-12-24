package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.branchAcross
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The stretch of where a fillet's tube meets a face, its two ends and a point between them known, as an edge's are when
 * the round beside it is made smaller. It is walked from the point between to each end, with no search of a region.
 */
class BranchBetweenKnownEndsWorkTest {
    private val upright = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), UPRIGHT)
    private val ball = Sphere(Frame(Vec3(UPRIGHT, 0.0, 0.0), Vec3.X, Vec3.Y), BALL)
    private val loop = assertIs<SurfaceIntersection.Curves>(intersect(upright, ball, Tolerance.DEFAULT)).curves
        .filterIsInstance<IntersectionCurve>().first()
    private val tube = Pipe(loop, TUBE, upright, 0.0)
    private val plane = Plane(Frame(Vec3(UPRIGHT, 0.3, 0.0), Vec3(1.0, 0.2, 0.0).normalized(), Vec3(0.0, 0.1, 1.0).normalized()))

    /** The curve the two meet in, as a search of the whole region finds it. */
    private val searched = assertIs<SurfaceIntersection.Curves>(
        intersect(plane, tube, Tolerance.DEFAULT, Aabb(Vec3(UPRIGHT - ROOM, -ROOM, -ROOM), Vec3(UPRIGHT + ROOM, ROOM, ROOM))),
    ).curves.first()
    private val from = searched.parameter(searched.point(0.0))
    private val points = listOf(0.0, SHARE, 2 * SHARE).map { searched.point(from + it) }

    @Test
    fun aStretchBetweenItsEndsIsWalkedWithNoSearch() {
        val before = TracingWork.cells
        val found = assertNotNull(branchAcross(plane, tube, Tolerance.DEFAULT, points[1], points[0] to points[2]))
        assertEquals(0L, TracingWork.cells - before, "cells looked at")
        (0..STEPS).map { searched.point(from + 2 * SHARE * it / STEPS) }.forEach { p ->
            val away = found.point(found.parameter(p)).distanceTo(p)
            assertTrue(away <= Tolerance.DEFAULT.linear, "the walked stretch passes $away from $p")
        }
    }

    @Test
    fun noStretchIsToldWhereTheEndsAreNotOnEitherSideOrNotOnTheCurve() {
        assertNull(branchAcross(plane, tube, Tolerance.DEFAULT, points[0], points[1] to points[2]), "both ends one way")
        val off = points[2] + tube.gradient(points[2]).normalized() * TUBE / 4.0
        assertNull(branchAcross(plane, tube, Tolerance.DEFAULT, points[1], points[0] to off), "an end off the curve")
    }

    private companion object {
        const val UPRIGHT = 6.0
        const val BALL = 2.0
        const val TUBE = 0.5
        const val ROOM = 4.0
        const val SHARE = 0.2
        const val STEPS = 16
    }
}
