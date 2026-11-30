package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.threadRidge
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A curve traced on another thread's copies of two surfaces and put back on the surfaces themselves is the curve traced
 * on those, point for point to the last bit: which of the pieces a Boolean's traces are shared out among traces a
 * meeting changes run to run, and a collision search's volumes moved in their last digits as it did.
 */
class TracedOnCopiesJvmTest {
    private fun <T> onAFreshThread(work: () -> T): T = Executors.newSingleThreadExecutor().let { thread ->
        try {
            thread.submit(Callable { work() }).get()
        } finally {
            thread.shutdown()
        }
    }

    // A bore's cylinder through a thread's flank, a ruled B-spline: a helix found over the flank's own parameters.
    private fun surfaces(): Pair<Surface, Surface> = Cylinder(Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), BORE) to flank().surface

    private fun flank() = threadRidge().faces.first { it.name.toString().contains("under") }

    // Where the curve is wanted: about the flank's face.
    private val region = flank().bounds.let { Aabb(it.min - Vec3(1.0, 1.0, 1.0), it.max + Vec3(1.0, 1.0, 1.0)) }

    private fun curves(meeting: SurfaceIntersection): List<IntersectionCurve> =
        assertIs<SurfaceIntersection.Curves>(meeting).curves.map { assertIs<IntersectionCurve>(it) }

    @Test
    fun aCurveTracedOnCopiesIsTheCurveTracedOnTheSurfaces() {
        val (bore, flank) = surfaces()
        val own = curves(onAFreshThread { intersect(bore, flank, Tolerance.DEFAULT, region) })
        val (boreAgain, flankAgain) = surfaces()
        val (a, b) = boreAgain.unshared() to flankAgain.unshared()
        val aside = curves(
            onAFreshThread {
                intersectAside(Meet(a, b, Tolerance.DEFAULT, region, null), { true }).onto(a, b, boreAgain, flankAgain)
            },
        )
        assertTrue(own.isNotEmpty())
        assertEquals(own.size, aside.size)
        own.zip(aside).forEach { (traced, putBack) ->
            assertTrue(putBack.first === boreAgain && putBack.second === flankAgain, "put back on the surfaces themselves")
            val (from, to) = 0.0 to traced.trace.lengths.last()
            (0..SAMPLES).map { from + (to - from) * it / SAMPLES }.forEach { t ->
                val (p, q) = traced.point(t) to putBack.point(t)
                assertEquals(listOf(p.x, p.y, p.z).map(Double::toRawBits), listOf(q.x, q.y, q.z).map(Double::toRawBits), "at $t: $p and $q")
            }
        }
    }

    private companion object {
        const val BORE = 3.4
        const val SAMPLES = 400
    }
}
