package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A point's foot on a traced curve, asked beside the point asked before, is stepped to from where that point's foot
 * was found: the curve's point there is kept, and one more is projected onto both surfaces, not two as from the foot
 * on the trace's cubics. A solve closing
 * in on a point of a fillet's pipe asks the pipe's spine the foot of each step, each a hair from the last. The foot
 * found is the one found with nothing kept. Counted, never timed.
 */
class FootBesideTheLastTest {
    private val torus = Torus(Frame.WORLD, 10.0, 3.0)
    private val bore = Cylinder(Frame(Vec3(10.0, 0.0, 0.7), Vec3.Y, Vec3.Z), 2.0)

    private fun branch() = (
        intersect(torus, bore, Tolerance.DEFAULT, Aabb(Vec3(5.0, -4.0, -4.0), Vec3(15.0, 4.0, 4.0))) as SurfaceIntersection.Curves
        ).curves.first() as IntersectionCurve

    private fun asked(curve: IntersectionCurve) =
        (1..ASKED).map { curve.knots.first() + (curve.knots.last() - curve.knots.first()) * (it - 0.5) / ASKED }

    /** The points a solve closes in through: each a tenth as far from [p] as the one before, along [way]. */
    private fun closingIn(p: Vec3, way: Vec3): List<Vec3> = generateSequence(HAIR) { it / 10 }.take(STEPS).map { p + way * it }.toList()

    @Test
    fun pointsClosingInOnOneProjectOnePointOfTheCurveEachAndFindTheFeetFoundAlone() {
        val curve = branch()
        asked(curve).forEach { t ->
            val p = curve.point(t) + Vec3.Y * OFF
            curve.parameter(p)
            val way = curve.derivative(t).normalized()
            val before = TracingWork.curvePoints
            val feet = closingIn(p, way).map { it to curve.parameter(it) }
            val projected = TracingWork.curvePoints - before
            // A foot searched for as any point takes two: the first of them may be, as far from the point asked before as it is.
            assertTrue(projected < 2 * STEPS, "$projected points of the curve projected for $STEPS feet at $t")
            feet.forEach { (point, at) ->
                val alone = branch().parameter(point)
                assertTrue(abs(at - alone) * curve.derivative(t).length <= SETTLED, "foot $at beside the last, $alone alone, at $t")
            }
        }
    }

    @Test
    fun aPointFarFromTheLastIsSearchedForAsAnyPoint() {
        val curve = branch()
        val ts = asked(curve)
        val points = ts.map { curve.point(it) + Vec3.Y * OFF }
        val alone = points.map { branch().parameter(it) }
        assertEquals(alone, points.map(curve::parameter), "feet of points asked in turn along the curve")
    }

    private companion object {
        const val ASKED = 20
        const val OFF = 0.3
        const val STEPS = 6
        const val HAIR = 1e-7

        /** A foot's steps end within this of it. */
        const val SETTLED = 1e-12
    }
}
