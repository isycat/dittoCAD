package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val RADIUS = 60.0
private const val HEIGHT = 12.0

/**
 * A round wall a file writes as one rational B-spline, four quarter circles round, straight up: its knots between the
 * quarters are written twice, as a rational circle's are, and it turns no corner there. A plane across it meets it in
 * one closed curve, as it meets a cylinder, not in pieces that stop at each quarter; a cap on it moved past where the
 * file ends it still meets it.
 */
class RoundSplineWallTest {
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

    private fun across(surface: BSplineSurface, z: Double): SurfaceIntersection {
        val plane = Plane(Frame(Vec3(0.0, 0.0, z), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0)))
        val reach = 2 * RADIUS
        return intersect(plane, surface, Tolerance.DEFAULT, Aabb(Vec3(-reach, -reach, -reach), Vec3(reach, reach, reach + z)))
    }

    @Test
    fun aPlaneMeetsTheWallInOneClosedCurve() {
        val curves = (across(wall, HEIGHT / 2) as SurfaceIntersection.Curves).curves
        assertEquals(1, curves.size, "one curve round: $curves")
        val period = assertNotNull(curves.single().period, "the curve closes")
        assertTrue(abs(period - 2 * PI * RADIUS) <= 2 * PI * RADIUS * 1e-3, "round the wall: $period")
    }

    @Test
    fun theWallRunsOnStraightPastItsEnds() {
        val on = wall.runOnPastBorders(4 * HEIGHT, Tolerance.DEFAULT)
        assertNotNull(on.periodU, "still closed round")
        val (low, high) = on.knotsV.first() to on.knotsV.last()
        val z = listOf(low, high).map { on.point(Vec2(0.5, it)).z }
        assertTrue(z[0] <= -3 * HEIGHT && z[1] >= 4 * HEIGHT, "it runs on both ways: $z")
        listOf(0.3, 1.7, 3.2).forEach { u ->
            listOf(low, (low + high) / 2, high).forEach { v ->
                val p = on.point(Vec2(u, v))
                assertTrue(abs(sqrt(p.x * p.x + p.y * p.y) - RADIUS) <= 1e-9, "on the round wall at $p")
            }
        }
        val curves = (across(on, HEIGHT + 5.0) as SurfaceIntersection.Curves).curves
        assertEquals(1, curves.size, "a cap moved past the file's end meets it: $curves")
    }
}
