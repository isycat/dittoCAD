package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PIECES = 10
private const val STEP = 1.0

/** How far the curve's last control point lies off the wall: a few tolerances, as a file's hole edge leaving a wall does. */
private const val RISE = 5e-3

/** A file's tolerance, loose enough that the curve stays within it of the wall for millimetres. */
private val FILE = Tolerance(linear = 9.2e-4)

/**
 * A file's spline edge that touches a wall and curves slowly away from it is met at the touch alone, though it stays
 * within the tolerance of the wall for millimetres; one that runs along the wall and then leaves it is met where it
 * comes onto it and where it leaves it, at the last place it lies on it. Each place within the tolerance it was asked
 * at was a meeting: the hinge hole's edge on the nozzle case's floor round was split a fifth of a millimetre along,
 * a micron off the wall, and moving the round inward was refused.
 */
class TouchOrRunAlongTest {
    private val wall = Plane(Frame(Vec3(0.0, 10.0, 0.0), Vec3.X, Vec3.Z))

    /** A cubic spline along the wall, its control points [lying] on it, the rest rising off it as the square of how far past. */
    private fun edge(lying: Int): BSplineCurve {
        val rising = (PIECES + 3 - lying).toDouble()
        return BSplineCurve(
            3,
            cubicKnots(PIECES),
            (0 until PIECES + 3).map { i ->
                val past = maxOf(0, i - lying + 1).toDouble()
                Vec3(i * STEP, 10.0 + RISE * past * past / (rising * rising), 7.0 + i * STEP)
            },
        )
    }

    private fun contacts(curve: BSplineCurve) = curveSurfaceContact(curve, curve.from, curve.to, wall, FILE).also {
        assertTrue(!it.liesOnSurface, "the curve leaves the wall")
    }.parameters

    @Test
    fun aCurveThatTouchesAndCurvesAwayIsMetOnceAtTheTouch() {
        val curve = edge(lying = 2)
        val within = (0..PIECES * 10).map { curve.from + (curve.to - curve.from) * it / (PIECES * 10) }
            .last { abs(wall.signedDistance(curve.point(it))) <= FILE.linear }
        assertTrue(curve.point(within).distanceTo(curve.point(curve.from)) > 0.3, "the curve stays within the tolerance a while")
        assertEquals(listOf(curve.from), contacts(curve))
    }

    @Test
    fun aCurveThatRunsAlongAndLeavesIsMetWhereItLeaves() {
        val curve = edge(lying = 5)
        val met = contacts(curve)
        assertEquals(2, met.size, "met at $met")
        assertEquals(curve.from, met.first())
        val leaves = met.last()
        assertEquals(0.0, wall.signedDistance(curve.point(leaves)), 1e-12, "it leaves the wall where it last lies on it")
        val past = curve.point(leaves + (curve.to - curve.from) / (PIECES * 10))
        assertTrue(abs(wall.signedDistance(past)) > 0.0, "past where it is met it is off the wall: met at $met")
    }
}
