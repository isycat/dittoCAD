package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val STEPS = 10
private const val LENGTH = 6.0

/**
 * A ray is proven clear of a B-spline surface from its pieces' control points, with no search of the surface: the
 * check of a file's solid fires rays past its B-spline faces, and searched each one for a meeting that most never had
 * (the wabeco file's slow solid, report 335).
 */
class BSplineClearTest {
    /** A ramp of [STEPS] pieces climbing along x, two wide along y, bowed a little: its box is the whole cube it crosses. */
    private val ramp = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0) + (0..STEPS).map(Int::toDouble) + listOf(STEPS.toDouble(), STEPS.toDouble()),
        listOf(0.0, 0.0, 1.0, 1.0),
        (0 until STEPS + 2).map { i ->
            val along = i * STEPS / (STEPS + 1.0)
            listOf(Vec3(along, 0.0, along + 0.2 * (i % 2)), Vec3(along, 2.0, along + 0.2 * (i % 2)))
        },
    )

    /** A ray along y from [x] and [z], through the ramp's box from side to side. */
    private fun mayMeet(x: Double, z: Double) = ramp.piecesMet(Vec3(x, -2.0, z), Vec3.Y, LENGTH, Tolerance.DEFAULT.linear).isNotEmpty()

    @Test
    fun aRayThroughTheSurfacesBoxButOffItsPiecesIsClear() {
        assertFalse(mayMeet(8.0, 2.0), "under the ramp's high end")
        assertFalse(mayMeet(2.0, 8.0), "over the ramp's low end")
    }

    /** Rays square to the ramp's climb, from above it and from beyond both its ends. */
    @Test
    fun aRayThatMeetsTheSurfaceIsNeverCalledClear() {
        val down = Vec3(1.0, 0.0, -1.0).normalized()
        val rays = (-16..48).map { it / 4.0 }.flatMap { a -> listOf(0.5, 1.0, 1.9).map { y -> Vec3(a, y, a + 3.0) } }
        val meeting = rays.filter { from ->
            // Beyond the ramp's ends a ray still crosses the plane its last piece runs on in: only points of the ramp count.
            curveSurfaceContact(Line(from, down), 0.0, LENGTH, ramp, Tolerance.DEFAULT).parameters.map { from + down * it }
                .any { it.distanceTo(ramp.point(ramp.parameters(it))) <= Tolerance.DEFAULT.linear }
        }
        assertTrue(meeting.size > STEPS, "rays meet the ramp: ${meeting.size}")
        assertTrue(meeting.size < rays.size, "rays pass beyond the ramp's ends")
        meeting.forEach { from ->
            assertTrue(ramp.piecesMet(from, down, LENGTH, Tolerance.DEFAULT.linear).isNotEmpty(), "the ray from $from meets the ramp")
        }
    }
}
