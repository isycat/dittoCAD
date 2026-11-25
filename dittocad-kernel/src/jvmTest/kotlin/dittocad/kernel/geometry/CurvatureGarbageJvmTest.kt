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
 * A B-spline's bends are read at every point of its spread. Each made the second derivatives with a dozen vectors on
 * the way and five matrices besides; they are worked out in numbers now.
 */
@Alone
class CurvatureGarbageJvmTest {
    private val surface: BSplineSurface = run {
        val knots = List(4) { 0.0 } + List(SIZE - 4) { it + 1.0 } + List(4) { SIZE - 3.0 }
        val net = List(SIZE) { i -> List(SIZE) { j -> Vec3(i.toDouble(), j.toDouble(), 0.6 * sin(i * 1.1) * cos(j * 0.8)) } }
        BSplineSurface(3, 3, knots, knots, net)
    }

    private val span = SIZE - 3.0

    private val spread = List(ASKED) { k -> Vec2(span * ((k * 0.618034) % 1.0), span * ((k * 0.414214) % 1.0)) }

    /** The bytes [ask] leaves behind for each of [ASKED], once the machine has settled on its code. */
    private fun leftByEach(ask: () -> Unit): Long {
        repeat(ROUNDS) { ask() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        ask()
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / ASKED
    }

    @Test
    fun aBendLeavesLittleBehind() {
        val each = leftByEach { for (uv in spread) sink += surface.curvature(uv) }
        assertTrue(each <= BEND_BYTES, "$each bytes left by each bend")
    }

    private var sink = 0.0

    private companion object {
        const val SIZE = 9
        const val ASKED = 20_000
        const val ROUNDS = 30

        /** Nothing measured alone, the numbers' array left on the stack; 296 before. At most the array and the normal. */
        const val BEND_BYTES = 220L
    }
}
