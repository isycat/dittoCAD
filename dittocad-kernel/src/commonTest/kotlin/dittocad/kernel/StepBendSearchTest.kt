package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 60.0
private const val HEIGHT = 12.0

/**
 * A walk along where a B-spline meets another surface tries each step at a dozen lengths, longest first, and most are
 * too long: each is told so by the first point of the spline's spread too sharp for it, not by a search for the
 * sharpest of all within its reach. On a file's bearing housing and its brake key, the spline's bend was searched for
 * thirteen times a step, most of all the time the walk took (2026-11-26).
 */
class StepBendSearchTest {
    private val wall = run {
        val w = sqrt(0.5)
        val around =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0),
            listOf(0.0, 0.0, HEIGHT, HEIGHT),
            around.map { (x, y) -> listOf(Vec3(x * RADIUS, y * RADIUS, 0.0), Vec3(x * RADIUS, y * RADIUS, HEIGHT)) },
            around.indices.map { if (it % 2 == 0) listOf(1.0, 1.0) else listOf(w, w) },
        )
    }

    @Test
    fun aStepTooLongIsNotSearchedForTheSharpestBend() {
        // A cylinder across the wall, its axis level: it meets the wall in two loops.
        val cylinder = Cylinder(Frame(Vec3(0.0, 0.0, HEIGHT / 2), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0)), HEIGHT / 4)
        val reach = 2 * RADIUS
        val (lengths, searches) = TracingWork.stepLengths to TracingWork.bendSearches
        val met = intersect(cylinder, wall, Tolerance.DEFAULT, Aabb(Vec3(-reach, -reach, -reach), Vec3(reach, reach, reach)))
        val tried = TracingWork.stepLengths - lengths
        val searched = TracingWork.bendSearches - searches
        assertEquals(2, (met as SurfaceIntersection.Curves).curves.size, "two loops")
        // The rest of the walk, each step's curvature and the seeds, searches for the bend about as many times again as
        // lengths are tried: with each length searched for as well, 3974 searches over 1656 lengths.
        assertTrue(tried > 0 && searched < 2 * tried, "$searched searches for the bend over $tried lengths of a step tried")
    }
}
