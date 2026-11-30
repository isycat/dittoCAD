package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where a wavy spline edge passes to and fro through a spline sheet, as a thread's edge through the other part's thread
 * in a collision search: each turn of its distance between two crossings is placed by golden section, a search of the
 * sheet's spread at every step, and it went on to sixty steps, far past where the distance found changes by a share of
 * the tolerance. A turn that already lies past the sheet by more than the tolerance is placed no further: which side it
 * lies on is all a crossing is told by.
 */
class ExtremeWorkTest {
    @Test
    fun aWavyEdgeThroughASplineSheetPlacesEachTurnToAShareOfTheTolerance() {
        val points = (0..WAVES).map { Vec3(it * 0.25, 0.3, if (it % 2 == 0) AMPLITUDE else -AMPLITUDE) }
        val knots = List(4) { 0.0 } + (1 until points.size - 3).map { it.toDouble() } + List(4) { (points.size - 3).toDouble() }
        val curve = BSplineCurve(3, knots, points)
        val along = 0 until 4
        val sheet = BSplineSurface(
            3,
            3,
            cubicKnots(1),
            cubicKnots(1),
            along.map { i -> along.map { j -> Vec3(i * WAVES * 0.25 / 3, j * 0.2, (i * j % 2) * 0.01) } },
        )
        val before = curve.evaluations
        val contact = curveSurfaceContact(curve, curve.from, curve.to, sheet, Tolerance.DEFAULT)
        val asked = curve.evaluations - before
        contact.parameters.forEach { assertTrue(abs(sheet.signedDistance(curve.point(it))) <= Tolerance.DEFAULT.linear) }
        assertEquals(CROSSINGS, contact.parameters.size)
        assertTrue(asked <= MOST_EVALUATIONS, "the edge was asked $asked evaluations")
    }
}

private const val WAVES = 40
private const val AMPLITUDE = 0.5
private const val CROSSINGS = 40

/** Over the 836 evaluations it takes, and under the 2 552 it took placing each turn to a share of the tolerance. */
private const val MOST_EVALUATIONS = 1_000L
