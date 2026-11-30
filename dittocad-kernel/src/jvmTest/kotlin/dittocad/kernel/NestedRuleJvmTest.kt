package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val BORE = 3.4
private const val BLOCK = 12.0
private const val HEIGHT = 11.0

/**
 * Mass properties summed by nested rules: a Kronrod rule reads every point of the Gauss rule it extends, so checking
 * that a piece has converged costs no point twice. The overlap of a thread with a bored block, whose faces meet along
 * traced curves on a B-spline flank, is the collision search's commonest measure.
 */
class NestedRuleJvmTest {
    private fun overlap(): Body {
        val drill = cylinder(BORE, HEIGHT + 2.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y))
        val block = Booleans.subtract(box(BLOCK, BLOCK, HEIGHT, Vec3(-BLOCK / 2, -BLOCK / 2, 0.0)), drill).orThrow()
        return assertIs<Outcome.Done<Body>>(Booleans.intersect(block, threadRidge()) { true }).value
    }

    private fun <T> onAFreshThread(work: () -> T): T = Executors.newSingleThreadExecutor().let { thread ->
        try {
            thread.submit(Callable { work() }).get()
        } finally {
            thread.shutdown()
        }
    }

    private fun bits(of: MassProperties) = listOf(of.volume, of.area, of.centroid.x, of.centroid.y, of.centroid.z).map { it.toRawBits() }

    @Test
    fun anOverlapAlongAThreadIsMeasuredInFewPoints() {
        val body = overlap()
        val points = onAFreshThread {
            val before = MeasureWork.points
            MassProperties.of(body)
            MeasureWork.points - before
        }
        assertTrue(points <= MOST_POINTS, "an integrand was asked at $points points")
    }

    /**
     * The same shape measured on any number of threads at once, again and again, each time on copies of its faces and
     * surfaces whose kept answers are their own, is measured the very same to the last bit: no sum depends on which
     * thread works it out, on what that thread measured before, or on the order threads finish in.
     */
    @Test
    fun measuredOnAnyNumberOfThreadsTheAnswerIsTheSame() {
        val made = onAFreshThread { overlap() }
        val copy = { made.transformed(Transform.IDENTITY) }
        val reference = onAFreshThread { bits(MassProperties.of(copy())) }
        for (width in WIDTHS) {
            val threads = Executors.newFixedThreadPool(width)
            try {
                val asked = (0 until 2 * width).map { threads.submit(Callable { bits(MassProperties.of(copy())) }) }
                asked.forEach { assertEquals(reference, it.get(), "measured on $width threads") }
            } finally {
                threads.shutdown()
            }
        }
    }

    private companion object {
        val WIDTHS = listOf(1, 2, 4)

        /** 138,264 points by the Gauss rules of eight and sixteen points, both summed; 117,201 by the nested rules. */
        const val MOST_POINTS = 125_000L
    }
}
