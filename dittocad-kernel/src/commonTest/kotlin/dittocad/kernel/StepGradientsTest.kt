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

private const val RADIUS = 64.0
private const val HEIGHT = 12.0

/**
 * A walk along where two surfaces meet asks each surface's gradient at the point it stands on for the crossing angle,
 * again for each length of step tried for the bend between there and the step's end, and again at that end for its
 * tangent and the next step: each surface's gradient at a point is taken once. Taken anew at each asking, the gradients
 * were the largest part of the garbage the RC buggy's collision search left that was not already counted (2026-12-01).
 */
class StepGradientsTest {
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
    fun eachSurfacesGradientAtAPointIsTakenOnce() {
        // A cylinder across the wall, its axis level: it meets the wall in two loops. Neither is StepBendSearchTest's:
        // a thread keeps the intersections it worked out lately, and one asked there would be read here, not traced.
        val cylinder = Cylinder(Frame(Vec3(0.0, 0.0, HEIGHT / 2), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0)), HEIGHT / 5)
        val reach = 2 * RADIUS
        val (lengths, gradients) = TracingWork.stepLengths to TracingWork.gradients
        val met = intersect(cylinder, wall, Tolerance.DEFAULT, Aabb(Vec3(-reach, -reach, -reach), Vec3(reach, reach, reach)))
        val tried = TracingWork.stepLengths - lengths
        val taken = TracingWork.gradients - gradients
        assertEquals(2, (met as SurfaceIntersection.Curves).curves.size, "two loops")
        // Taken anew at each asking: 17232 gradients over 2760 lengths; once a point, 3675, the same now each step tries a
        // length or two from twice the step before, 568 in all.
        assertTrue(tried > 0 && taken <= GRADIENTS, "$taken gradients taken over $tried lengths of a step tried")
    }

    private companion object {
        const val GRADIENTS = 3_700
    }
}
