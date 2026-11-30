package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * An edge's points are found on its curve again and again as a collision search measures the faces it bounds. A point off
 * the curve searched each of the curve's spread near it for where a step from it heads: a pair, a triple and a list for
 * each, a vector for every step of that, and its numbers boxed. Each search now leaves a fifth of that.
 */
@Alone
class NearestOnCurveGarbageJvmTest {
    private val curve: BSplineCurve = run {
        val points = List(POINTS) { Vec3(it * 0.5, sin(it * 0.7), 0.3 * cos(it * 0.4)) }
        val knots = List(4) { 0.0 } + List(POINTS - 4) { it + 1.0 } + List(4) { POINTS - 3.0 }
        BSplineCurve(3, knots, points, null)
    }

    @Test
    fun aPointOffTheCurveIsFoundOnItLeavingLittleBehind() {
        // Points a little off the curve, where the search runs again from each of the spread that may lie nearer.
        val sought = List(SOUGHT) { k ->
            val t = (POINTS - 3.0) * ((k * 0.618034) % 1.0)
            curve.point(t) + Vec3(0.0, 0.0, 0.05 + 0.2 * ((k * 0.414214) % 1.0))
        }
        val search = { for (p in sought) sink += curve.parameter(p) }
        repeat(ROUNDS) { search() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        search()
        val each = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / SOUGHT
        assertTrue(each <= BYTES_EACH, "$each bytes left by each point found on the curve")
    }

    private var sink = 0.0

    private companion object {
        const val POINTS = 30
        const val SOUGHT = 5_000
        const val ROUNDS = 30

        /** 976 measured; 5,525 before, each of the spread searched with its pairs, vectors and boxed numbers. */
        const val BYTES_EACH = 1_400L
    }
}
