package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A spline searched for where it meets a narrow round is asked more closely where it could pass through the round
 * between two places asked. A search carried on past the spline's own knots, as for a fillet that runs on past its
 * edge, asks no more places for how far past it is carried: out there the spline is its end pieces run on, and a
 * search five hundred units past a contact curve's knots made two million places and never ended.
 */
class SplinePastItsKnotsWorkTest {
    @Test
    fun aSearchCarriedFarPastTheKnotsAsksFewPlacesOutThere() {
        val round = Cylinder(Frame(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0)), TUBE)
        // Straight along the round, inside it all the way, so nothing ever shows a stretch of it clear of the round.
        val spline = BSplineCurve(3, listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0), List(4) { Vec3(LENGTH * it / 3, INSIDE, 0.0) })
        val before = CurveContactWork.distances
        assertTrue(curveSurfaceContact(spline, -FAR, 1.0 + FAR, round, Tolerance.DEFAULT).parameters.isEmpty())
        val asked = CurveContactWork.distances - before
        // Fewer than one place to each width of the round along the run past the knots at one end, whatever the run.
        assertTrue(asked < FAR * LENGTH / TUBE, "$asked places asked")
    }

    private companion object {
        const val TUBE = 0.5
        const val INSIDE = 0.2
        const val LENGTH = 10.0
        const val FAR = 500.0
    }
}
