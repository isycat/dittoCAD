package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Each curvature piece of a span works its patch's polynomials to the second order once ([Numerators]): the collision
 * search's pieces made 25 GB of garbage of them on the RC buggy. Of one weight throughout, as most surfaces are, the
 * polynomials less their middles are read as asked, never made, the products of the form's spread are worked into one
 * array, and the basis functions of a derivative are one array a way.
 */
@Alone
class NumeratorsGarbageJvmTest {
    // A bicubic patch of one weight over a span, bent both ways.
    private val patch = SpanPatch(
        DEGREE,
        DEGREE,
        ParameterSpan(0.0, 1.0, 0.0, 1.0),
        DoubleArray((DEGREE + 1) * (DEGREE + 1) * 4) { k ->
            val (point, part) = k / 4 to k % 4
            val (i, j) = point / (DEGREE + 1) to point % (DEGREE + 1)
            when (part) {
                0 -> i.toDouble()
                1 -> j.toDouble()
                2 -> 0.6 * sin(i * 1.1) * cos(j * 0.8)
                else -> 1.0
            }
        },
    )

    @Test
    fun aPatchsPolynomialsLeaveLittleBehind() {
        val along = Vec3(0.0, 0.0, 1.0)
        val work = {
            val numerators = Numerators(patch)
            sink += numerators.plainForm()?.first?.first ?: 0.0
            sink += numerators.off(null)[0] + numerators.off(along)[0]
        }
        repeat(ROUNDS) { work() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        repeat(ASKED) { work() }
        val each = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / ASKED
        assertTrue(each <= BYTES_EACH, "$each bytes left by each patch's polynomials")
    }

    private var sink = 0.0

    private companion object {
        const val DEGREE = 3
        const val ASKED = 20_000
        const val ROUNDS = 2_000

        /** What each patch's polynomials may leave: 5,577 bytes measured since the cross product's parts are made without pairs, 11,840 before. */
        const val BYTES_EACH = 5_680L
    }
}
