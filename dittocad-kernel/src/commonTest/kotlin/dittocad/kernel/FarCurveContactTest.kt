package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WAVES = 400
private const val RADIUS = 2.0

/** Over the 305 evaluations it takes, and under a third of the 3 190 it took searching every wave. */
private const val MOST_EVALUATIONS = 1_000L

/**
 * Where a long, wavy B-spline edge meets a cylinder it passes through only at one end, as a file's spline edge beside a
 * hole is asked by the check whether two edges of its face cross. Its distance from a plane, a cylinder, a sphere or a
 * torus is the distance, so a stretch of the curve that lies further from the surface than it can run in that stretch
 * is passed over; each wave's turn was searched to sixty steps, where the surface is millimetres away (the Wabeco
 * file's read was more than half this).
 */
class FarCurveContactTest {
    @Test
    fun aCurveFarFromACylinderIsAskedOnlyNearIt() {
        // From the cylinder's axis out along x, waving in z: it leaves the cylinder once, at x = RADIUS.
        val points = (0..WAVES).map { Vec3(it * 0.1, 0.0, if (it % 2 == 0) 0.5 else -0.5) }
        val knots = List(4) { 0.0 } + (1 until points.size - 3).map { it.toDouble() } + List(4) { (points.size - 3).toDouble() }
        val curve = BSplineCurve(3, knots, points)
        val cylinder = Cylinder(Frame.WORLD, RADIUS)
        val before = curve.evaluations
        val contact = curveSurfaceContact(curve, curve.from, curve.to, cylinder, Tolerance.DEFAULT)
        val asked = curve.evaluations - before
        assertEquals(1, contact.parameters.size, "where it leaves the cylinder")
        assertTrue(abs(cylinder.signedDistance(curve.point(contact.parameters.single()))) <= Tolerance.DEFAULT.linear)
        assertTrue(asked <= MOST_EVALUATIONS, "the curve was asked $asked evaluations")
    }
}
