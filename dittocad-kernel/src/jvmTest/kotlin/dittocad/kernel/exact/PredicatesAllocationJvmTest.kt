package dittocad.kernel.exact

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The floating-point fast paths of [Predicates.orient3d] and [Predicates.inCircle] decide general-position inputs
 * without allocating temporary difference vectors: previously each call created three vectors (120 bytes in 3D,
 * 96 bytes in 2D) on the hot path of every triangulation and spatial test.
 */
@Alone
class PredicatesAllocationJvmTest {
    private val points3 = Random(SEED_3D).let { random ->
        List(COUNT) { Vec3(random.nextDouble(-10.0, 10.0), random.nextDouble(-10.0, 10.0), random.nextDouble(-10.0, 10.0)) }
    }

    private val points2 = Random(SEED_2D).let { random ->
        List(COUNT) { Vec2(random.nextDouble(-10.0, 10.0), random.nextDouble(-10.0, 10.0)) }
    }

    private fun allocated(): Long =
        (ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).getThreadAllocatedBytes(Thread.currentThread().id)

    private fun runOrient3d(): Int {
        var sum = 0
        for (i in 0 until COUNT - 3) {
            sum += Predicates.orient3d(points3[i], points3[i + 1], points3[i + 2], points3[i + 3])
        }
        return sum
    }

    private fun runInCircle(): Int {
        var sum = 0
        for (i in 0 until COUNT - 3) {
            sum += Predicates.inCircle(points2[i], points2[i + 1], points2[i + 2], points2[i + 3])
        }
        return sum
    }

    @Test
    fun orient3dFastPathAllocatesNothing() {
        var guard = 0
        repeat(WARMUP) { guard += runOrient3d() }
        val before = allocated()
        repeat(MEASURE) { guard += runOrient3d() }
        val bytesEach = (allocated() - before).toDouble() / (MEASURE * (COUNT - 3))
        assertTrue(guard != Int.MIN_VALUE && bytesEach < MAX_BYTES_EACH, "orient3d allocated $bytesEach bytes/call")
    }

    @Test
    fun inCircleFastPathAllocatesNothing() {
        var guard = 0
        repeat(WARMUP) { guard += runInCircle() }
        val expansionsBefore = PredicateWork.expansions
        val before = allocated()
        repeat(MEASURE) { guard += runInCircle() }
        val bytesEach = (allocated() - before).toDouble() / (MEASURE * (COUNT - 3))
        assertEquals(expansionsBefore, PredicateWork.expansions, "all general-position inputs use the float filter")
        assertTrue(guard != Int.MIN_VALUE && bytesEach < MAX_BYTES_EACH, "inCircle allocated $bytesEach bytes/call")
    }

    private companion object {
        const val SEED_3D = 41
        const val SEED_2D = 43
        const val COUNT = 256
        const val WARMUP = 200
        const val MEASURE = 40
        const val MAX_BYTES_EACH = 4.0
    }
}
