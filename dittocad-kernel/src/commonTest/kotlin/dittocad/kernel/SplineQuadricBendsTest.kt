package dittocad.kernel

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SplineQuadricBends
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The bound on where a B-spline meets a plane, read from the plane's height along the spline, is at least how sharply
 * the curve bends at each of its points, measured through three of its points close together: where a curve runs past
 * the spline's border, along its slope carried on, it holds no bound, for no span holds the curve there; and the bound
 * of each span asked is kept, not the last span's alone.
 */
class SplineQuadricBendsTest {
    @Test
    fun theBoundIsAtLeastTheCurvesOwnBendAllAlongIt() {
        val flank = threadRidge().faces[0].surface
        val plane = Plane(Frame(Vec3(0.0, 0.0, 5.0), Vec3.X, Vec3.Y))
        val met = intersect(plane, flank, Tolerance.DEFAULT, Aabb(Vec3(-20.0, -20.0, -20.0), Vec3(20.0, 20.0, 20.0)))
        val bends = assertNotNull(SplineQuadricBends.of(plane, flank))
        var asked = 0
        (met as SurfaceIntersection.Curves).curves.forEach { curve ->
            val traced = curve as IntersectionCurve
            val (from, to) = traced.knots.first() to traced.knots.last()
            val count = 2000
            val points = (0..count).map { traced.point(from + (to - from) * it / count) }
            for (k in 1 until count step 10) {
                val (p, q, r) = Triple(points[k - 1], points[k], points[k + 1])
                val bend = 2 * ((q - p) cross (r - p)).length / ((q - p).length * (r - q).length * (r - p).length)
                val bound = bends.bend(q, q, 1e-3, 0.0)
                assertTrue(bend <= bound, "at $q the curve bends by $bend, over its bound $bound")
                asked++
            }
        }
        assertTrue(asked > 0)
    }
}
