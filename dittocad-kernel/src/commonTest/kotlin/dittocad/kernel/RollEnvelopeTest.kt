package dittocad.kernel

import dittocad.kernel.construct.RollEnvelope
import dittocad.kernel.construct.RollGraph
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RollEnvelopeTest {
    private val radius = 10.0
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    // The product of two rational circular arcs is a torus, here cut from the 7:24:25 triangle.
    private fun elbow(bump: Double): BSplineSurface {
        val near = 7.0 / 25
        val far = 24.0 / 25
        val rows = listOf(-near to far, 0.0 to 1 / far, near to far)
        val columns = listOf(0.0 to 1.0, 1.0 to 1.0, 1.0 to 0.0)
        val net = rows.mapIndexed { i, (y, z) ->
            columns.mapIndexed { j, (x, dr) ->
                val push = if (i == 1 && j == 1) bump else 0.0
                Vec3(x + push, (radius + dr) * y, (radius + dr) * z)
            }
        }
        val weights = listOf(1.0, far, 1.0).map { w -> listOf(w, w * sqrt(0.5), w) }
        return BSplineSurface(2, 2, knots, knots, net, weights)
    }

    private fun fits(spline: BSplineSurface): Boolean {
        fun height(t: Double) = sqrt(radius * radius - t * t)
        fun position(t: Double) = Vec3(0.0, t, height(t))
        fun tangent(t: Double) = Vec3(0.0, 1.0, -t / height(t))
        fun bound(low: Double, high: Double): Double? {
            val t = max(abs(low), abs(high))
            if (t >= radius) return null
            val h = height(t)
            return radius * radius / (h * h * h)
        }
        val graph = RollGraph(Vec3.ZERO, Vec3.Y, ::position, ::tangent, ::bound)
        return RollEnvelope(spline, 1.0, LOOSEST_FIT, graph).holds()
    }

    @Test
    fun acceptsTheWholeTorusPatch() {
        assertTrue(fits(elbow(0.0)))
    }

    @Test
    fun rejectsAnOutwardBumpWithEveryBoundaryCurveUnchanged() {
        assertFalse(fits(elbow(0.1)))
    }

    @Test
    fun rejectsAnInwardDentWithEveryBoundaryCurveUnchanged() {
        assertFalse(fits(elbow(-0.1)))
    }
}
