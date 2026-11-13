package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RADIUS = 520.0
private const val SLOPE = 0.035
private const val HEIGHT = 3.0
private const val SWEEP = 0.9
private const val RISE = 0.5
private const val PIECES = 64
private const val STEP = 1e-6

/** How far the fitted top's ends stop short of the sides, round the axis, in mm: well inside a file's tolerance. */
private const val GAP = 1e-5

/**
 * A small face on a cone whose apex lies far away, its sides and top B-spline curves, as a robot file's draft brings it: its
 * area is measured from the face itself, not from the apex fifteen metres off (a public KR600 file's face was 1.5 % short).
 */
class FarApexAreaTest {
    private val axis = Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))
    private val cone = Cone(axis, RADIUS, SLOPE)

    private fun at(u: Double, v: Double) = Vec3(cos(u), sin(u), 0.0) * (RADIUS + SLOPE * v) + Vec3(0.0, 0.0, v)

    /** A side from the bottom at [u] to the top, as a cubic B-spline whose speed changes along it. */
    private fun side(u: Double, from: Vertex, to: Vertex): Edge {
        val points = listOf(0.0, 0.1, 0.5, 1.0).map { at(u, top(u) * it) }
        return Edge(BSplineCurve(3, listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0), points), 0.0, 1.0, from, to)
    }

    private fun level(v: Double) = Circle(Frame(Vec3(0.0, 0.0, v), axis.x, axis.y), RADIUS + SLOPE * v)

    /** The height of the face's top at [u]: it rises across the face, as the draft's top edge does. */
    private fun top(u: Double) = HEIGHT + RISE * u / SWEEP

    /**
     * The face's top from [u] = [SWEEP] back to 0, fitted as a file fits a curve on a cone: cubic pieces, each matching
     * the curve and its tangent at its ends, within a ten-thousandth of a millimetre of the cone. Like a file's, its ends
     * miss the sides' by [GAP]: measured from the apex, so small a gap weighs as the whole cone below it.
     */
    private fun fittedTop(): BSplineCurve {
        val gap = GAP / RADIUS
        val curve = { t: Double -> (SWEEP + gap - (SWEEP + 2 * gap) * t).let { u -> at(u, top(u)) } }
        val slope = { t: Double -> (curve(t + STEP) - curve(t - STEP)) / (2 * STEP) }
        val points = (0 until PIECES).flatMap { i ->
            val (t0, t1) = i.toDouble() / PIECES to (i + 1.0) / PIECES
            val h = (t1 - t0) / 3
            listOf(curve(t0), curve(t0) + slope(t0) * h, curve(t1) - slope(t1) * h)
        } + curve(1.0)
        val knots = listOf(0.0) + (0..PIECES).flatMap { i -> List(3) { i.toDouble() / PIECES } } + 1.0
        return BSplineCurve(3, knots, points)
    }

    @Test
    fun aSmallFaceFarFromItsApexMeasuresExactly() {
        val (a, b, c, d) = listOf(at(0.0, 0.0), at(SWEEP, 0.0), at(SWEEP, top(SWEEP)), at(0.0, top(0.0))).map(::Vertex)
        val loop = Loop(
            listOf(
                Coedge(Edge(level(0.0), 0.0, SWEEP, a, b), true),
                Coedge(side(SWEEP, b, c), true),
                Coedge(Edge(fittedTop(), 0.0, 1.0, c, d), true),
                Coedge(side(0.0, a, d), false),
            ),
        )
        val face = Face(cone, true, listOf(loop), FaceName("draft"))
        // The top is linear in u: the mean of its height, and of its square, across the face.
        val (low, high) = top(0.0) to top(SWEEP)
        val exact = sqrt(1.0 + SLOPE * SLOPE) * SWEEP * (RADIUS * (low + high) / 2 + SLOPE * (low * low + low * high + high * high) / 6)
        val measured = face.area()
        assertTrue(abs(measured - exact) <= exact * 1e-6, "the face measures $measured, $exact")
    }
}
