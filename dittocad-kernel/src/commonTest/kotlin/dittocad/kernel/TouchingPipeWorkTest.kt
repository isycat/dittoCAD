package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet round an ellipse rolls along a plane a cylinder touches, so pipe and cylinder touch at a point and cross
 * through it: a fillet on a curved edge ending where a wall runs smoothly into a round. The curves leave the point as
 * caps solved for along their own directions. Every point found on the crossing asked every cap for its nearest
 * point, steps within steps on the pipe's spine: 20 s for this one pair. A cap is asked only for a point it reaches,
 * at once where the point is its own, and not where the point lies clear of it to one side.
 */
class TouchingPipeWorkTest {
    @Test
    fun aPipeTouchingACylinderSolvesItsCapsOnlyNearThem() {
        val spine = Ellipse(Frame(Vec3(38.0, 20.4, -45.0), Vec3.Y, Vec3.Z), 60.55377775168119, 58.0)
        val before = TracingWork.capPoints
        val pipe = Pipe(spine, 2.0, Plane(Frame(Vec3(40.0, 0.0, 0.0), Vec3.Y, Vec3.Z)), -3.9072845485366337)
        val cylinder = Cylinder(Frame(Vec3(34.0, 24.0, 0.0), Vec3.X, Vec3.Y), 6.0)
        val touch = Vec3(40.0, 24.0, 12.897410060754183)
        val region = Aabb(touch - Vec3(REGION, REGION, REGION), touch + Vec3(REGION, REGION, REGION))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(pipe, cylinder, Tolerance.DEFAULT, region))
        assertEquals(2, found.curves.size, "the curves through the touching point: ${found.curves}")
        val solved = TracingWork.capPoints - before
        assertTrue(solved <= CAP_POINTS, "the caps were solved for $solved points")
        found.curves.forEach { curve ->
            val branch = assertIs<TouchingBranch>(curve)
            (0..SAMPLES).map { branch.point(branch.span * it / SAMPLES) }.forEach { p ->
                val off = maxOf(abs(pipe.signedDistance(p)), abs(cylinder.signedDistance(p)))
                assertTrue(off <= 1e-6, "a curve's point at $p lies $off off a surface")
            }
        }
    }

    private companion object {
        const val REGION = 8.0
        const val SAMPLES = 32

        /** The most points the caps are solved for; 3,305 measured, 151,825 before. */
        const val CAP_POINTS = 5_000L
    }
}
