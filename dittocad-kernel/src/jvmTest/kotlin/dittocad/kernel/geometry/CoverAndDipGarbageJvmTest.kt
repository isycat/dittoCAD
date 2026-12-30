package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Allocation checks for the scalar spline distance/gap reader ([signedAndGapInto]), primitive dip-search workspace
 * ([SpreadStarts], [DipRecord]), and parameter-space patch cover search ([tracedBranches]).
 */
@Alone
class CoverAndDipGarbageJvmTest {
    private fun ridgedSurface(spansU: Int, spansV: Int, rational: Boolean): BSplineSurface {
        val knotsU = List(4) { 0.0 } + List(spansU - 1) { it + 1.0 } + List(4) { spansU.toDouble() }
        val knotsV = List(4) { 0.0 } + List(spansV - 1) { it + 1.0 } + List(4) { spansV.toDouble() }
        val rows = spansU + 3
        val cols = spansV + 3
        val net = List(rows) { i ->
            List(cols) { j -> Vec3(i * 0.5, j.toDouble(), 0.8 * sin(i * 2.1) + 0.2 * cos(j * 0.9)) }
        }
        val weights = List(rows) { i -> List(cols) { j -> 1.0 + 0.15 * sin(i * 1.1 + j * 0.7) } }.takeIf { rational }
        return BSplineSurface(3, 3, knotsU, knotsV, net, weights)
    }

    @Test
    fun signedAndGapIntoLeavesNoVectorsBehind() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val out = DoubleArray(2)
        for (rational in listOf(false, true)) {
            val surface = ridgedSurface(6, 6, rational)
            val uvs = List(SCALAR_ASKED) { k -> Vec2(6.0 * ((k * 0.618034) % 1.0), 6.0 * ((k * 0.414214) % 1.0)) }
            val points = uvs.map { uv -> surface.point(uv) + surface.normal(uv) * 0.2 }
            val run = {
                for (k in uvs.indices) {
                    surface.signedAndGapInto(points[k], uvs[k], out)
                    sink += out[0] + out[1]
                }
            }
            repeat(SCALAR_ROUNDS) { run() }
            val before = bean.getThreadAllocatedBytes(threadId)
            run()
            val each = (bean.getThreadAllocatedBytes(threadId) - before) / SCALAR_ASKED
            assertTrue(each <= SCALAR_BYTES_EACH, "$each bytes per signedAndGapInto (rational=$rational)")
        }
    }

    @Test
    fun ridgedDipSearchStaysLeanWithoutSpreadDipAllocations() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val surface = ridgedSurface(DIP_SPANS, DIP_SPANS, rational = false)
        val span = DIP_SPANS.toDouble()
        val sought = List(DIP_SOUGHT) { k ->
            val uv = Vec2(span * ((k * 0.618034) % 1.0), span * ((k * 0.414214) % 1.0))
            surface.point(uv) + Vec3(0.3 * sin(k * 1.3), 0.0, 0.4 + 0.6 * ((k * 0.7548777) % 1.0))
        }
        val search = { for (p in sought) sink += surface.parameters(p).x }
        repeat(DIP_ROUNDS) { search() }
        val beforeBytes = bean.getThreadAllocatedBytes(threadId)
        val beforeModelled = surface.modelled
        search()
        val each = (bean.getThreadAllocatedBytes(threadId) - beforeBytes) / DIP_SOUGHT
        assertTrue(surface.modelled > beforeModelled, "no dip was modelled")
        assertTrue(each <= DIP_BYTES_EACH, "$each bytes per dip search query")
    }

    @Test
    fun localCoverSearchGarbageDoesNotGrowWithUnrelatedSpans() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.15), Vec3.X, Vec3.Y))
        val region = Aabb(Vec3(2.2, 0.8, -0.8), Vec3(3.0, 2.2, 0.8))
        val bytesPerTrace = listOf(FEW_SPANS, MANY_SPANS).map { spans ->
            val surface = ridgedSurface(spans, 2, rational = false)
            val run = {
                repeat(COVER_BATCH) { sink += tracedBranches(plane, surface, region, past = 0.0).curves.size }
            }
            repeat(COVER_ROUNDS) { run() }
            val before = bean.getThreadAllocatedBytes(threadId)
            run()
            (bean.getThreadAllocatedBytes(threadId) - before) / COVER_BATCH
        }
        val few = bytesPerTrace.first()
        val many = bytesPerTrace.last()
        assertTrue(few > 0L)
        assertTrue(many <= few * SAME_WITHIN_PERCENT / PERCENT, "$many bytes on $MANY_SPANS spans vs $few on $FEW_SPANS spans")
    }

    private var sink = 0.0

    private companion object {
        const val SCALAR_ASKED = 20_000
        const val SCALAR_ROUNDS = 25
        const val SCALAR_BYTES_EACH = 16L

        const val DIP_SPANS = 13
        const val DIP_SOUGHT = 4_000
        const val DIP_ROUNDS = 20
        const val DIP_BYTES_EACH = 1_500L

        const val FEW_SPANS = 12
        const val MANY_SPANS = 200
        const val COVER_BATCH = 20
        const val COVER_ROUNDS = 10
        const val PERCENT = 100
        const val SAME_WITHIN_PERCENT = 130
    }
}
