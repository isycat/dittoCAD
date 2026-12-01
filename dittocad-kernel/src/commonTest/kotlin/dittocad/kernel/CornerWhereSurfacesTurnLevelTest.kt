package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A curve that runs into a B-spline's corner where the surface it is met with touches it, as a seal's plane rests on
 * the spline it is drawn on: the surfaces turn level as the curve comes in, its steps shrink with their angle, and no
 * step reached the corner, so the pair was refused as meeting through a point where they touch.
 */
class CornerWhereSurfacesTurnLevelTest {
    @Test
    fun aCurveIntoACornerWhereTheSurfacesTurnLevelEndsThere() {
        // z = (x − 1)² − y² over the unit square: level with z = 0 at its corner (1, 0), which it meets along y = 1 − x.
        val rise = listOf(1.0, 0.0, 0.0)
        val fall = listOf(0.0, 0.0, 1.0)
        val net = List(3) { i -> List(3) { j -> Vec3(i / 2.0, j / 2.0, rise[i] - fall[j]) } }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val saddle = BSplineSurface(2, 2, knots, knots, net)
        val floor = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y))
        val region = Aabb(Vec3(-0.01, -0.01, -1.01), Vec3(1.01, 1.01, 1.01))
        val met = assertIs<SurfaceIntersection.Curves>(intersect(floor, saddle, Tolerance.DEFAULT, region, 0.0))
        assertTrue(met.curves.isNotEmpty(), "the curve along y = 1 − x")
    }
}
