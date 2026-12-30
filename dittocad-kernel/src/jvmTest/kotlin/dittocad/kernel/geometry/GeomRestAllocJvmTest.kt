package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Linear solves in [BothSheets] and clearance checks in [Ruled] run inside tight loops. Primitive loops and
 * pre-indexed checks leave zero heap garbage behind per call.
 */
@Alone
class GeomRestAllocJvmTest {
    private fun bytesEach(calls: Int, run: () -> Unit): Long {
        repeat(WARMUP) { run() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        run()
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - before) / calls
    }

    @Test
    fun solvedAndRuledClearanceAllocateNothing() {
        val template = doubleArrayOf(
            4.0, 1.0, -1.0, 0.5,
            1.0, 5.0, 0.5, -1.0,
            -1.0, 0.5, 6.0, 1.0,
            0.5, -1.0, 1.0, 4.0,
        )
        val system = DoubleArray(16)
        val rhs = DoubleArray(4)
        val solveBytes = bytesEach(ASKED) {
            repeat(ASKED) {
                template.copyInto(system)
                rhs[0] = 1.0
                rhs[1] = 2.0
                rhs[2] = 3.0
                rhs[3] = 4.0
                if (solved(system, rhs)) sink += rhs[0]
            }
        }
        assertTrue(solveBytes == 0L, "$solveBytes B/call in solved()")

        val ruled = Ruled(Circle(Frame.WORLD, 10.0), Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 12.0))
        val far = Vec3(40.0, 15.0, 5.0)
        // Warm lazy searchedBoxes before measuring clearance.
        ruled.clearance(far)
        val clearanceBytes = bytesEach(ASKED) {
            repeat(ASKED) { sink += ruled.clearance(far) }
        }
        assertTrue(clearanceBytes == 0L, "$clearanceBytes B/call in Ruled.clearance()")
    }

    private var sink = 0.0

    private companion object {
        const val ASKED = 20_000
        const val WARMUP = 30
    }
}
