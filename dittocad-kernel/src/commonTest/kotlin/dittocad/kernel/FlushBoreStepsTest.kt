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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 5.0
private const val HEIGHT = 12.0

/**
 * A bore a file writes as a B-spline, round its whole circle, about a pin tilted in it by a fraction of a degree, so
 * that the two meet nearly flush at the bore's ends: the curve where they meet bends about as the bore does, though
 * the two cross at a quarter of a degree. Each step of a walk along it was proven by the two surfaces' bends added over
 * the sine they cross at, hundreds of times the curve's own: halving the angle doubled the steps, 600,000 lengths of a
 * step tried at a quarter of a degree, and the RC buggy's bearing housing about its brake key took thousands of steps a
 * curve. Proven from the pin's implicit value along the bore, the steps are as many at any angle.
 */
class FlushBoreStepsTest {
    private val bore = run {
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

    /** The lengths of a step tried along where the bore meets a pin tilted by [degrees] about its middle, reaching it halfway between its middle and ends. */
    private fun stepsTried(degrees: Double): Long {
        val tilt = degrees * PI / 180
        val pin = RADIUS - HEIGHT / 4 * sin(tilt)
        val cylinder = Cylinder(Frame(Vec3(0.0, 0.0, HEIGHT / 2), Vec3(cos(tilt), 0.0, -sin(tilt)), Vec3(0.0, 1.0, 0.0)), pin)
        val reach = 2 * HEIGHT
        val before = TracingWork.stepLengths
        val met = intersect(cylinder, bore, Tolerance.DEFAULT, Aabb(Vec3(-reach, -reach, -reach), Vec3(reach, reach, reach)))
        assertEquals(2, (met as SurfaceIntersection.Curves).curves.size, "a loop at each end at $degrees°")
        return TracingWork.stepLengths - before
    }

    @Test
    fun aBoreAboutAPinNearlyFlushIsWalkedInStepsThatDoNotGrowAsTheAngleShrinks() {
        val steep = stepsTried(2.0)
        val flush = stepsTried(0.25)
        // 1,478 at 2° and 1,659 at a quarter of a degree, the few more beside the bore's seam, where the curve may run past
        // the spline's border and its steps are proven by the bends added; by those alone, 60,700 and 607,000.
        assertTrue(flush <= steep + steep / 4, "$flush lengths tried at 0.25°, $steep at 2°")
        assertTrue(steep < 2_000, "$steep lengths tried at 2°")
    }
}
