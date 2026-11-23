package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.DisplacingWork
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.halved
import dittocad.kernel.math.Frame
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A curve halved has a knot more in the middle of each of its pieces and is the same curve: its points are where they
 * were at every parameter. A knot put in remakes only the control points of the piece it is put in: halving a curve of
 * over a thousand control points, as a file's edge fitted finely and a curve made finer to follow a move, remade them
 * all and made a new curve for each knot, the most of a corner's move on a large imported part.
 */
class HalvedCurveTest {
    @Test
    fun aHalvedCurveIsTheSameCurveWithAKnotInEachPiece() {
        val curve = Circle(Frame.WORLD, RADIUS).asCubic(0.0, 1.5 * PI, FIT)
        val pieces = curve.knots.distinct().size - 1
        assertTrue(curve.points.size > MANY, "the curve has over a thousand controls: ${curve.points.size}")
        val before = DisplacingWork.curvePoints
        val halved = curve.halved()
        val remade = DisplacingWork.curvePoints - before
        assertEquals(curve.knots.size + pieces, halved.knots.size, "a knot more in each of $pieces pieces")
        assertEquals(curve.points.size + pieces, halved.points.size)
        val off = (0..SAMPLES).maxOf { k ->
            val t = curve.from + (curve.to - curve.from) * k / SAMPLES
            halved.point(t).distanceTo(curve.point(t))
        }
        assertTrue(off <= SAME, "the halved curve lies off the curve by $off")
        assertTrue(remade <= pieces * curve.degree, "control points remade: $remade for $pieces knots")
    }

    private companion object {
        const val RADIUS = 9.0
        const val FIT = 1e-9
        const val MANY = 1000
        const val SAMPLES = 997
        const val SAME = 1e-12
    }
}
