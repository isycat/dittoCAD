package dittocad.kernel

import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.bendAlongTube
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A pipe about an ellipse that bends tighter at its ends than the pipe is wide folds only inside those ends: beside its
 * long sides, and outside it, the pipe bends by a bound.
 */
class PipeRoundATightEllipseTest {
    @Test
    fun aPipeIsBoundedWhereverItDoesNotFold() {
        listOf(Ellipse(Frame.WORLD, LONG, SHORT), Ellipse(Frame.WORLD, SHORT, LONG)).forEach { spine ->
            val pipe = Pipe(spine, RADIUS, Plane(Frame.WORLD), -PI)
            val (side, tip) = if (spine.major > spine.minor) Vec3.Y to Vec3.X else Vec3.X to Vec3.Y
            listOf(side * (SHORT - RADIUS), side * (SHORT + RADIUS), tip * (LONG + RADIUS)).forEach { p ->
                val bound = pipe.curvatureBound(p, REACH)
                assertTrue(bound.isFinite() && bound >= 1.0 / RADIUS, "bounded at $p: $bound")
            }
            assertEquals(Double.POSITIVE_INFINITY, pipe.curvatureBound(tip * (LONG - RADIUS), REACH), "unbounded where it folds")
        }
    }

    @Test
    fun noPointWithinReachBendsMoreThanTheBound() {
        val spine = Ellipse(Frame.WORLD, LONG, SHORT)
        (0 until AROUND).forEach { i ->
            val foot = 2.0 * PI * i / AROUND
            listOf(-RADIUS, 0.0, RADIUS).forEach { aside ->
                val p = beside(spine, foot, aside)
                val bound = spine.bendAlongTube(p, WAY)
                val most = (0 until AROUND).maxOf { j ->
                    val q = p + (Vec3.X * cos(2.0 * PI * j / AROUND) + Vec3.Y * sin(2.0 * PI * j / AROUND)) * WAY
                    bendAt(spine, q)
                }
                assertTrue(most <= bound * (1.0 + ROUNDED), "at $foot, $aside aside: bends $most, bound $bound")
            }
        }
    }

    private fun beside(spine: Ellipse, t: Double, aside: Double): Vec3 =
        spine.point(t) + (spine.derivative(t).normalized() cross Vec3.Z) * aside

    /** How sharply the curve through [q] that keeps its distance from [spine] bends. */
    private fun bendAt(spine: Ellipse, q: Vec3): Double {
        val t = spine.parameter(q)
        val round = spine.derivative(t).length.let { it * it * it } / (LONG * SHORT)
        val inward = Vec3.Z cross spine.derivative(t).normalized()
        val gap = round - ((q - spine.point(t)) dot inward)
        return if (gap > 0.0) 1.0 / gap else Double.POSITIVE_INFINITY
    }

    private companion object {
        const val LONG = 3.0
        const val SHORT = 0.45
        const val RADIUS = 0.3
        const val REACH = 1e-3
        const val WAY = 1e-2
        const val AROUND = 90
        const val ROUNDED = 1e-9
    }
}
