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
 * A collision search asks a B-spline surface for its point and its normal at one set of parameters after another. Each
 * evaluation was kept as an object holding three new vectors, the normal crossed and scaled two more and its
 * derivatives handed out in a pair: a tenth of what the search left behind it. Each now leaves only what it hands out.
 */
@Alone
class PointAndNormalGarbageJvmTest {
    private fun surface(rational: Boolean): BSplineSurface {
        val net = List(SIZE) { i -> List(SIZE) { j -> Vec3(i.toDouble(), j.toDouble(), 0.4 * sin(i * 1.3) * cos(j * 0.9)) } }
        val knots = List(4) { 0.0 } + List(SIZE - 4) { it + 1.0 } + List(4) { SIZE - 3.0 }
        val weights = List(SIZE) { i -> List(SIZE) { j -> 1.0 + 0.2 * sin(i + 2.0 * j) } }.takeIf { rational }
        return BSplineSurface(3, 3, knots, knots, net, weights)
    }

    /** The bytes asking [surface] for its point and then its normal leaves behind at each of many parameters. */
    private fun leftByEach(surface: BSplineSurface): Long {
        val span = SIZE - 3.0
        val at = List(ASKED) { Vec2(span * ((it * 0.618034) % 1.0), span * ((it * 0.414214) % 1.0)) }
        val ask = { for (uv in at) sink += surface.point(uv).x + surface.normal(uv).z }
        repeat(ROUNDS) { ask() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        ask()
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / ASKED
    }

    @Test
    fun aPointAndItsNormalLeaveOnlyTheTwoVectorsBehind() {
        val each = listOf(false, true).map { leftByEach(surface(it)) }
        val told = "${each.joinToString(" and ")} bytes left by each point and normal, polynomial and rational"
        assertTrue(each.all { it <= BYTES_EACH }, told)
    }

    private var sink = 0.0

    private companion object {
        const val SIZE = 9
        const val ASKED = 20_000
        const val ROUNDS = 30

        /** The two vectors handed out, 40 bytes each: 80 measured, and 152 before, the evaluation kept as an object. */
        const val BYTES_EACH = 120L
    }
}
