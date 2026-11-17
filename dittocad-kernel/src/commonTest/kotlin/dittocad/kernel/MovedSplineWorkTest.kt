package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BasisWork
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A B-spline moved works out nothing of its knots: each step of a drag of a group of parts moved every B-spline
 * surface of them, and working out each moved copy's pieces and samples was most of the step (Wabeco, a group of 20
 * parts: 13 ms a step, 57% of it in moved surfaces). What a moved copy is asked is worked out when it is asked.
 */
class MovedSplineWorkTest {
    @Test
    fun aMovedSurfaceAndCurveWorkOutNothingOfTheirKnots() {
        val curve = longCurve(PIECES)
        val wall = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), curve.knots, listOf(curve.points, longCurve(PIECES, 5.0).points))
        val move = Transform.translation(Vec3(3.0, -2.0, 7.0))
        val before = BasisWork.prepared
        val (movedWall, movedCurve) = wall.transformed(move) to curve.transformed(move)
        assertEquals(before, BasisWork.prepared, "no basis worked out its pieces for the moved copies")
        val at = Vec2(0.5, PIECES / 3.0)
        assertTrue(movedWall.point(at).distanceTo(move.point(wall.point(at))) < EXACT, "the moved surface is the surface moved")
        assertTrue(movedCurve.point(at.y).distanceTo(move.point(curve.point(at.y))) < EXACT, "the moved curve is the curve moved")
    }

    private companion object {
        const val PIECES = 12
        const val EXACT = 1e-9
    }
}
