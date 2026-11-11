package dittocad.exchange.step

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A fillet's face on a torus, a quarter of the tube round part of the ring, as some files bound one: the two rims of
 * the quarter and two edges across it that run out along a rim, so at their corners they leave the tube as the rim
 * does. The torus's seam is put where the face is not, off the quarter it covers (report 340).
 */
class TorusSeamTest {
    private val torus = Torus(Frame.WORLD, 24.3, 0.7)
    private val low = -PI / 2
    private val high = 0.0

    private fun at(u: Double, v: Double): Vec3 = torus.point(Vec2(u, v))

    /** An edge on the torus through [steps] points, a polyline of them, from [uv] at 0 to it at 1. */
    private fun across(from: Vertex, to: Vertex, uv: (Double) -> Pair<Double, Double>): Edge {
        val points = (0..STEPS).map { k -> uv(k.toDouble() / STEPS).let { (u, v) -> at(u, v) } }
        val knots = listOf(0.0) + (0..STEPS).map { it.toDouble() / STEPS } + 1.0
        return Edge(BSplineCurve(1, knots, points), 0.0, 1.0, from, to)
    }

    @Test
    fun aQuarterTubeFilletWhoseEdgesRunOutAlongItsRimsIsSeamedOffIt() {
        val (a, b, c, d) = listOf(0.0 to low, 1.0 to low, 1.3 to high, -0.3 to high).map { (u, v) -> Vertex(at(u, v)) }
        val lowRim = Edge(Circle(Frame(Vec3(0.0, 0.0, -0.7), Vec3.X, Vec3.Y), 24.3), 0.0, 1.0, a, b)
        val highRim = Edge(Circle(Frame.WORLD, 25.0), -0.3, 1.3, d, c)
        // Each runs along the low rim where it meets it: the rate of the tube's angle is nothing there.
        val rising = across(b, c) { s -> (1.0 + 0.3 * s) to (low + (high - low) * s * s) }
        val falling = across(d, a) { s -> (-0.3 + 0.3 * s) to (low + (high - low) * (1 - s) * (1 - s)) }
        val loop = Loop(listOf(Coedge(lowRim, true), Coedge(rising, true), Coedge(highRim, false), Coedge(falling, true)))
        val seam = seamed(torus, listOf(loop), forward = true, "fillet").seam
        assertTrue(seam < low || seam > high, "the seam at $seam is off the quarter from $low to $high")
    }

    private companion object {
        const val STEPS = 64
    }
}
