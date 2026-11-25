package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A trace across a B-spline surface asks how sharply the surface may bend near each point it steps to. Each bound
 * made two functions, a search state and the bound boxed; it now makes one object.
 */
@Alone
class CurvatureBoundGarbageJvmTest {
    private val surface: BSplineSurface = run {
        val knots = List(4) { 0.0 } + List(SIZE - 4) { it + 1.0 } + List(4) { SIZE - 3.0 }
        val net = List(SIZE) { i -> List(SIZE) { j -> Vec3(i.toDouble(), j.toDouble(), 0.6 * sin(i * 1.1) * cos(j * 0.8)) } }
        BSplineSurface(3, 3, knots, knots, net)
    }

    @Test
    fun aBendBoundLeavesLittleBehind() {
        val span = SIZE - 3.0
        val near = List(ASKED) { k ->
            val uv = Vec2(span * ((k * 0.618034) % 1.0), span * ((k * 0.414214) % 1.0))
            surface.point(uv) + Vec3(0.0, 0.0, 0.1)
        }
        val ask = { for (p in near) sink += surface.curvatureBound(p, REACH) }
        repeat(ROUNDS) { ask() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        ask()
        val each = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / ASKED
        assertTrue(each <= BYTES_EACH, "$each bytes left by each bound")
    }

    private var sink = 0.0

    private companion object {
        const val SIZE = 9
        const val ASKED = 20_000
        const val ROUNDS = 30
        const val REACH = 0.5

        /** The one object, 40 bytes: 40 measured, and 112 before. */
        const val BYTES_EACH = 72L
    }
}
