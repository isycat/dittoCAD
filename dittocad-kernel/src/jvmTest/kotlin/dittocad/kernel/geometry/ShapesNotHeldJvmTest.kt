package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What is read of a surface's shape goes with the surface once nothing holds it, whether or not the app comes to rest:
 * the list of shapes read since the last rest held each strongly, and the kernel's tests, which never rest, ran out of
 * heap. Counted in the bytes held after a collection, never timed.
 */
@Alone
class ShapesNotHeldJvmTest {
    private fun surface(lift: Double): BSplineSurface {
        val knots = List(DEGREE) { 0.0 } + List(SPANS + 1) { it.toDouble() } + List(DEGREE) { SPANS.toDouble() }
        val size = SPANS + DEGREE
        val net = List(size) { i -> List(size) { j -> Vec3(i.toDouble(), j.toDouble(), lift + sin(i * 0.9 + lift) * cos(j * 0.7)) } }
        return BSplineSurface(DEGREE, DEGREE, knots, knots, net)
    }

    /** The heap in use once collected. */
    private fun used(): Long {
        val memory = ManagementFactory.getMemoryMXBean()
        memory.gc()
        return memory.heapMemoryUsage.used
    }

    /** A surface's bends read, and the surface made for it. */
    private fun read(at: Int): BSplineSurface = surface(at.toDouble()).also { it.bends.bound(Vec3(2.0, 2.0, at.toDouble()), REACH) }

    @Test
    fun theShapesOfSurfacesNobodyHoldsAreNotHeld() {
        val start = used()
        val held = List(HELD) { read(it) }
        val each = (used() - start) / HELD
        val before = used()
        repeat(READ) { read(HELD + it) }
        val left = (used() - before) / READ
        println("bytes held by a surface read and kept: $each; by one read and let go: $left; ${AtRest.count} listed")
        assertTrue(held.size == HELD && each > 0, "surfaces read and kept hold their shapes")
        assertTrue(left * SHARE < each, "a surface let go holds $left bytes, a surface kept $each")
    }

    private companion object {
        const val DEGREE = 3
        const val SPANS = 8
        const val REACH = 0.5
        const val HELD = 40
        const val READ = 400

        /** What a surface let go may hold, a share of one kept: nothing, but for what a collection leaves of a list's nodes. */
        const val SHARE = 20
    }
}
