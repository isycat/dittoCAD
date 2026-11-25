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
 * A point beside a ridged surface, as beside a thread's flank, finds its nearest by searching again from the dips of
 * the surface's spread that may lie nearer than the first found. Each dip was a start, a lazy heading with its
 * function, and where it heads a model, two bends and three parameter pairs; they are now one object and numbers.
 */
@Alone
class DipSearchGarbageJvmTest {
    private val surface: BSplineSurface = run {
        val knots = List(4) { 0.0 } + List(SIZE - 4) { it + 1.0 } + List(4) { SIZE - 3.0 }
        val net = List(SIZE) { i -> List(SIZE) { j -> Vec3(i * 0.5, j.toDouble(), 0.8 * sin(i * 2.1) + 0.2 * cos(j * 0.9)) } }
        BSplineSurface(3, 3, knots, knots, net)
    }

    @Test
    fun aPointBesideRidgesIsFoundLeavingLittleBehind() {
        val span = SIZE - 3.0
        val sought = List(SOUGHT) { k ->
            val uv = Vec2(span * ((k * 0.618034) % 1.0), span * ((k * 0.414214) % 1.0))
            surface.point(uv) + Vec3(0.3 * sin(k * 1.3), 0.0, 0.4 + 0.6 * ((k * 0.7548777) % 1.0))
        }
        val search = { for (p in sought) sink += surface.parameters(p).x }
        repeat(ROUNDS) { search() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val (bytes, modelled) = bean.getThreadAllocatedBytes(Thread.currentThread().id) to surface.modelled
        search()
        val each = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / SOUGHT
        assertTrue(surface.modelled > modelled, "no dip was modelled")
        assertTrue(each <= BYTES_EACH, "$each bytes left by each point found beside the ridges")
    }

    private var sink = 0.0

    private companion object {
        const val SIZE = 16
        const val SOUGHT = 4_000
        const val ROUNDS = 20

        /** 1,651 measured; 5,275 before, each dip three objects and its heading six more, the searched listed anew for each. */
        const val BYTES_EACH = 2_200L
    }
}
