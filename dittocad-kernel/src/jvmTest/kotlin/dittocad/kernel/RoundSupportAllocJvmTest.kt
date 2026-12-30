package dittocad.kernel

import dittocad.kernel.construct.EdgeWalks
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Allocation ceiling on a 500-solid body proving `EdgeWalks` does local O(deg) work without rebuilding
 * whole-body edge/face maps or copying unrelated faces.
 */
@Alone
class RoundSupportAllocJvmTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun manyBoxes(count: Int): Pair<Body, Body> {
        val target = Solids.box(Vec3(4.0, 4.0, 4.0), "t", Frame.WORLD).orThrow()
        val extras = (0 until count).map { i ->
            Solids.box(Vec3(4.0, 4.0, 4.0), "u$i", Frame(Vec3(100.0 + i * 6.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        }
        val body = Body(target.faces + extras.flatMap { it.faces })
        // Prime carried body indexes once so the measurement reflects the query alone.
        body.facesOf
        body.facesAt
        return target to body
    }

    @Test
    fun edgeWalksAllocatesOnlyLocalBytesOnLargeBody() {
        val (target, body) = manyBoxes(UNRELATED)
        val edge = target.edges.first()
        val start = edge.startVertex
        val end = edge.endVertex

        repeat(WARMUP) { EdgeWalks(body) { true }.joined(start, end) }
        val before = threads.currentThreadAllocatedBytes
        repeat(RUNS) { EdgeWalks(body) { true }.joined(start, end) }
        val each = (threads.currentThreadAllocatedBytes - before) / RUNS
        assertTrue(each <= LOCAL_QUERY_BYTES, "EdgeWalks on 500-solid body left $each bytes/call (limit $LOCAL_QUERY_BYTES)")
    }

    private companion object {
        const val UNRELATED = 500
        const val WARMUP = 10
        const val RUNS = 100
        const val LOCAL_QUERY_BYTES = 16_384L
    }
}
