package dittocad.kernel.geometry

import dittocad.kernel.Alone
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Clamped knot checks and easing bound queries run inside tight recursive subdivisions. Primitive loops leave zero
 * heap garbage behind per call.
 */
@Alone
class GeomTailAllocJvmTest {
    private fun bytesEach(calls: Int, run: () -> Unit): Long {
        repeat(WARMUP) { run() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        run()
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - before) / calls
    }

    @Test
    fun isClampedAndEasingBoundsAllocateNothing() {
        val knots = List(4) { 0.0 } + List(16) { it + 1.0 } + List(4) { 17.0 }
        val clampedBytes = bytesEach(ASKED) {
            repeat(ASKED) { if (isClamped(3, knots)) sink += 1.0 }
        }
        assertTrue(clampedBytes == 0L, "$clampedBytes B/call in isClamped()")

        val easing = Easing(from = 1.0, to = 4.0, start = 0.0, end = 10.0)
        val rateBytes = bytesEach(ASKED) {
            repeat(ASKED) { sink += easing.rateMost(1.0, 9.0) }
        }
        val bendBytes = bytesEach(ASKED) {
            repeat(ASKED) { sink += easing.bendMost(1.0, 9.0) }
        }
        assertTrue(rateBytes == 0L, "$rateBytes B/call in Easing.rateMost()")
        assertTrue(bendBytes == 0L, "$bendBytes B/call in Easing.bendMost()")
    }

    private var sink = 0.0

    private companion object {
        const val ASKED = 20_000
        const val WARMUP = 30
    }
}
