package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A piece of the curve where two cylinders cross, cut where rounding puts its ends a hair beside the curve's own knots. */
class PieceOfAPathTest {
    @Test
    fun aPieceCutBesideAKnotHasNoPieceOfNoLength() {
        val path = path()
        val (first, last) = path.knots[3] to path.knots[path.knots.size - 4]
        val piece = path.between(first.nextDown(), last.nextUp())
        assertEquals(path.knots.size - 6, piece.knots.size)
        assertTrue(piece.knots.zipWithNext().all { (a, b) -> b > a })
        val length = piece.knots.last()
        for (t in listOf(0.0.nextDown(), 0.0, length, length.nextUp())) {
            assertTrue(piece.point(t).distanceTo(path.point(first + t)) < NEAR)
            assertTrue((piece.derivative(t).normalized() - path.derivative(first + t).normalized()).length < NEAR)
        }
    }

    private fun path(): IntersectionCurve {
        val wide = Cylinder(Frame.WORLD, 3.0)
        val narrow = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.X, Vec3.Y), 2.0)
        val region = Aabb(Vec3(1.0, -4.0, -4.0), Vec3(4.0, 4.0, 4.0))
        return (intersect(wide, narrow, Tolerance.DEFAULT, region) as SurfaceIntersection.Curves).curves.first() as IntersectionCurve
    }

    private companion object {
        const val NEAR = 1e-6
    }
}
