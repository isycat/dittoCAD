package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val DEGREE = 3
private const val SPREAD = PI / 3
private const val RADIUS = 3.0

/** How far from the point the patch closes to the cylinder passes. */
private const val CLEAR = 0.05

/** Where the patch closes to a point: away from the origin, as a file's part lies, so sums of its coordinates round. */
private val POINT = Vec3(45.0, -15.364808533280902, 19.2177470251924)
private const val CURVE_SAMPLES = 100

/** The most cells the patch is covered in to find where the cylinder crosses it, a quarter above what it takes. */
private const val MOST_CELLS = 115L

/**
 * A corner patch that closes to a point, one side of its net drawn into it as a file writes the end of a fitted fillet:
 * the points of that side are one, and the slope along it, summed from them, is what rounding leaves of nothing.
 */
private fun corner(): BSplineSurface {
    val knots = List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 }
    val across = List(DEGREE + 1) { 0.0 } + 0.571428571428571 + List(DEGREE + 1) { 1.0 }
    val net = (0..DEGREE + 1).map { i ->
        val angle = SPREAD * i / (DEGREE + 1)
        (0..DEGREE).map { j ->
            val out = RADIUS * j / DEGREE
            POINT + Vec3(out * cos(angle), out * sin(angle), -0.05 * out * out)
        }
    }
    return BSplineSurface(DEGREE, DEGREE, across, knots, net)
}

/**
 * A cylinder across a patch that closes to a point, passing a little off that point. Past the side drawn into the point
 * the patch was carried on as past any border, along a way read from that side's own slope, which is nothing but the
 * rounding of its points: patches out there lay anywhere, none was ever small, and the cut was given up as too
 * intricate after 200,000 cells (a file's door stop, a pocket moved 5 mm to where it cuts the end of a fitted fillet).
 * A side drawn into a point carries nothing on.
 */
class PointedBorderTest {
    @Test
    fun aCutPassingBesideThePointAPatchClosesToIsFound() {
        val patch = corner()
        val middle = SPREAD / 2
        val post = Cylinder(Frame.WORLD.copy(origin = POINT + Vec3(cos(middle), sin(middle), 0.0) * (RADIUS + CLEAR)), RADIUS)
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(patch, post, Tolerance.DEFAULT, patch.box))
        val cells = TracingWork.cells - before
        val curves = met.curves.filterIsInstance<IntersectionCurve>()
        assertTrue(curves.isNotEmpty(), "the cylinder crosses the patch")
        curves.forEach { curve ->
            (0..CURVE_SAMPLES).map { curve.point(curve.knots.last() * it / CURVE_SAMPLES) }.forEach {
                assertTrue(abs(post.signedDistance(it)) + abs(patch.signedDistance(it)) < 1e-9, "$it lies on both")
            }
        }
        assertTrue(cells <= MOST_CELLS, "$cells cells")
    }
}
