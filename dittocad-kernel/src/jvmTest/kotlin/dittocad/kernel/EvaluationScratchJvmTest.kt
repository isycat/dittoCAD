package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A B-spline surface is evaluated in an array that is the thread's own, its basis functions written there in place.
 * Each evaluation made a table of every degree's functions each way and arrays for what it summed, over a kilobyte on
 * a surface of the fifth degree: a picked face's range of moves on a file's solid left 16 GB behind it in nine seconds,
 * for the collector to clear while the app stood still.
 */
@Alone
class EvaluationScratchJvmTest {
    private val knots = List(DEGREE + 1) { 0.0 } + listOf(0.25, 0.5, 0.75) + List(DEGREE + 1) { 1.0 }
    private val along = knots.size - DEGREE - 1

    /** A sheet of hills, of the fifth degree each way. */
    private fun hills() = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        List(along) { i -> List(along) { j -> Vec3(i * PITCH, j * PITCH, sin(i * 0.9) * cos(j * 0.7)) } },
    )

    private val spread = (0 until SPREAD).flatMap { i -> (0 until SPREAD).map { j -> Vec2((i + 0.37) / SPREAD, (j + 0.61) / SPREAD) } }

    /** The surface's slopes at each of the spread, crossed: one evaluation each. */
    private fun slopes(surface: BSplineSurface): List<Vec3> = spread.map { uv -> surface.derivatives(uv).let { (du, dv) -> du cross dv } }

    /** The surface's point nearest a point above each of the spread: a search each, of some dozens of evaluations. */
    private fun nearest(surface: BSplineSurface): List<Vec3> = spread.zip(slopes(surface)) { uv, normal ->
        surface.point(surface.parameters(surface.point(uv) + normal.normalized() * LIFT))
    }

    /**
     * How many bytes [work] leaves behind for each evaluation of [surface] it asks, or for each of [among] where that is
     * given, once the machine has settled on its code.
     */
    private fun leftByEach(surface: BSplineSurface, among: Int? = null, work: (BSplineSurface) -> Any): Long {
        repeat(ROUNDS) { work(surface) }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val (bytes, evaluations) = bean.getThreadAllocatedBytes(Thread.currentThread().id) to surface.evaluations
        work(surface)
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / (among?.toLong() ?: (surface.evaluations - evaluations))
    }

    @Test
    fun anEvaluationLeavesLittleBehindIt() {
        val each = leftByEach(hills(), work = ::slopes)
        assertTrue(each <= BYTES_EACH, "$each bytes left behind by each evaluation")
        val searching = leftByEach(hills(), spread.size, ::nearest)
        assertTrue(searching <= BYTES_EACH_SEARCH, "$searching bytes left behind by each search")
    }

    @Test
    fun threadsEvaluatingOneSurfaceEachGetTheirOwnAnswers() {
        val expected = nearest(hills())
        val surface = hills()
        val found = (0 until THREADS).toList().parallelStream().map { nearest(surface) }.toList()
        found.forEach { assertEquals(expected, it) }
    }

    private companion object {
        const val DEGREE = 5
        const val PITCH = 2.0
        const val SPREAD = 24
        const val LIFT = 0.3
        const val ROUNDS = 20
        const val THREADS = 16

        /** The most bytes an evaluation may leave behind; 267 measured, and 1,747 before. */
        const val BYTES_EACH = 400L

        /**
         * The most each search for a nearest point may leave behind; 3,755 measured. Counted for each search, not for each
         * of its evaluations: a search that asks fewer leaves more behind for each, and leaves less. It was 4,402 while
         * each search made its own state and a pair for where it settled, 5,972 while the functions and row sums kept at a
         * parameter asked twice running were copied anew each time, and 47,828 when this bound was first set.
         */
        const val BYTES_EACH_SEARCH = 4_400L
    }
}
