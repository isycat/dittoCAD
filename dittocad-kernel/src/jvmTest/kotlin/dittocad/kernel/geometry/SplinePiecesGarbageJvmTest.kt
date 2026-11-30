package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Proving a B-spline lies on a plane cuts it into Bézier pieces by inserting knots. Each insertion copied every knot
 * and point the spline had, so a spline of many knots made garbage in the square of them: on the RC buggy the collision
 * search made more than half of its 2 to 4 GB a second there. Counted in the bytes left for each piece, never timed.
 */
@Alone
class SplinePiecesGarbageJvmTest {
    /** A flat sheet of [spans] by [spans] cubic spans lying on the plane z = 0. */
    private fun sheet(spans: Int): BSplineSurface {
        val knots = List(DEGREE) { 0.0 } + List(spans + 1) { it.toDouble() } + List(DEGREE) { spans.toDouble() }
        val size = spans + DEGREE
        val net = List(size) { i -> List(size) { j -> Vec3(i.toDouble(), j.toDouble(), 0.0) } }
        return BSplineSurface(DEGREE, DEGREE, knots, knots, net)
    }

    /** The bytes left by proving a sheet of [spans] by [spans] spans lies on the plane, for each of its pieces. */
    private fun leftByEachPiece(spans: Int): Long {
        val surface = sheet(spans)
        val plane = Plane(Frame.WORLD)
        repeat(ROUNDS) { assertTrue(surface.liesOn(plane, Tolerance.DEFAULT), "the sheet lies on its plane") }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        surface.liesOn(plane, Tolerance.DEFAULT)
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - before) / (spans.toLong() * spans)
    }

    @Test
    fun aPieceOfASplineOfManyKnotsCostsAboutWhatOneOfFewDoes() {
        val few = leftByEachPiece(FEW)
        val many = leftByEachPiece(MANY)
        println("bytes left for each piece: $few among $FEW by $FEW spans, $many among $MANY by $MANY")
        assertTrue(many <= few * SAME_WITHIN_PERCENT / PERCENT, "$many bytes a piece among $MANY spans, $few among $FEW")
    }

    private companion object {
        const val DEGREE = 3
        const val FEW = 4
        const val MANY = 40
        const val ROUNDS = 20
        const val PERCENT = 100

        /** A piece's own work is the same however many there are; only the lists of pieces grow with them. */
        const val SAME_WITHIN_PERCENT = 125
    }
}
