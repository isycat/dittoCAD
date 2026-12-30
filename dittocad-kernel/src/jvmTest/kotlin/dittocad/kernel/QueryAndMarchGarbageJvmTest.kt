package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.anyHolding
import dittocad.kernel.math.anyMeeting
import dittocad.kernel.math.countHoldingX
import dittocad.kernel.math.nearestPairs
import dittocad.kernel.math.sumNearPlane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Allocation checks for allocation-free BoxTree searches, NearestPairs, Body.locate, and Marcher walks.
 */
@Alone
class QueryAndMarchGarbageJvmTest {
    private val fit = Tolerance.DEFAULT

    private fun ridgedWall(spansU: Int): BSplineSurface {
        val knotsU = List(4) { 0.0 } + List(spansU - 1) { it + 1.0 } + List(4) { spansU.toDouble() }
        val knotsV = List(4) { 0.0 } + List(3) { it + 1.0 } + List(4) { 4.0 }
        val net = List(spansU + 3) { i ->
            List(7) { j -> Vec3(i * 0.5, j * 0.5, 0.35 * sin(i * 1.1) + 0.15 * cos(j * 0.9)) }
        }
        return BSplineSurface(3, 3, knotsU, knotsV, net)
    }

    @Test
    fun boxTreeSearchesAllocateAlmostNoBytesPerQuery() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val boxes = List(TREE_BOXES) { i ->
            val x = (i % 10) * 2.0
            val y = ((i / 10) % 10) * 2.0
            val z = (i / 100) * 2.0
            Aabb(x, y, z, x + 1.5, y + 1.5, z + 1.5)
        }
        val tree = BoxTree(boxes)
        val origin = Vec3(-1.0, 3.0, 3.0)
        val direction = Vec3(1.0, 0.2, 0.1).normalized()
        val planePoint = Vec3(4.0, 4.0, 4.0)
        val planeNormal = Vec3(0.6, 0.8, 0.0).normalized()
        val probe = Vec3(2.5, 2.5, 2.5)
        val run = {
            repeat(TREE_QUERIES) { k ->
                val offset = (k % 10) * 0.1
                if (tree.anyHolding(probe, 0.1) { it >= 0 }) sink += 1.0
                sink += tree.countHoldingX(2.5 + offset) { true }
                if (tree.anyMeeting(origin, direction, 30.0, 0.1) { it >= 0 }) sink += 1.0
                sink += tree.sumNearPlane(planePoint, planeNormal, 0.1) { 1 }
            }
        }
        repeat(WARM_ROUNDS) { run() }
        val before = bean.getThreadAllocatedBytes(threadId)
        run()
        val each = (bean.getThreadAllocatedBytes(threadId) - before) / TREE_QUERIES
        assertTrue(each <= TREE_BYTES_EACH, "$each bytes per 4 BoxTree queries")
    }

    @Test
    fun nearestPairsAllocatesFlatScratchIndependentOfTreeSize() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val move = Transform.translation(Vec3(0.2, 0.3, 0.1)) after Transform.rotation(Vec3.Z, PI / 6.0)
        val perQuery = listOf(SMALL_BOXES, LARGE_BOXES).map { count ->
            val a = BoxTree(List(count) { i -> Aabb(i * 3.0, 0.0, 0.0, i * 3.0 + 1.0, 1.0, 1.0) })
            val b = BoxTree(List(count) { i -> Aabb(i * 3.0 + 0.5, 0.0, 0.0, i * 3.0 + 1.5, 1.0, 1.0) })
            val run = {
                repeat(PAIR_QUERIES) {
                    var best = Double.POSITIVE_INFINITY
                    a.nearestPairs(b, move, { best }) { i, j ->
                        sink += i + j
                        best = 0.0
                    }
                }
            }
            repeat(WARM_ROUNDS) { run() }
            val before = bean.getThreadAllocatedBytes(threadId)
            run()
            (bean.getThreadAllocatedBytes(threadId) - before) / PAIR_QUERIES
        }
        assertTrue(perQuery.first() <= NEAREST_PAIRS_BYTES_EACH, "${perQuery.first()} bytes on $SMALL_BOXES boxes")
        assertTrue(perQuery.last() <= NEAREST_PAIRS_BYTES_EACH, "${perQuery.last()} bytes on $LARGE_BOXES boxes")
    }

    @Test
    fun bodyLocateAllocationsDoNotGrowWithUnrelatedFaces() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val base = Solids.box(Vec3(6.0, 6.0, 6.0), "base").orThrow()
        val probes = listOf(Vec3(3.0, 3.0, 3.0), Vec3(0.0, 3.0, 3.0), Vec3(1.5, 4.5, 2.5))
        val perQuery = listOf(FEW_BOXES, MANY_BOXES).map { unrelated ->
            val extra = (1..unrelated).flatMap { index ->
                val at = Frame(Vec3(20.0 + 5.0 * index, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "other$index", at).orThrow().faces
            }
            val body = Body(base.faces + extra)
            val run = {
                repeat(LOCATE_QUERIES) { k ->
                    val side = body.locate(probes[k % probes.size], fit)
                    if (side == Containment.INSIDE) sink += 1.0
                }
            }
            repeat(WARM_ROUNDS) { run() }
            val before = bean.getThreadAllocatedBytes(threadId)
            run()
            (bean.getThreadAllocatedBytes(threadId) - before) / LOCATE_QUERIES
        }
        val few = perQuery.first()
        val many = perQuery.last()
        assertTrue(few <= LOCATE_BYTES_EACH, "$few bytes per Body.locate on $FEW_BOXES boxes")
        assertTrue(many <= few * SAME_WITHIN_PERCENT / PERCENT, "$many bytes on $MANY_BOXES vs $few on $FEW_BOXES boxes")
    }

    @Test
    fun marcherWalkBytesDoNotGrowWithUnrelatedSpans() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val cylinder = Cylinder(Frame.fromZ(Vec3(3.0, 1.5, 0.0), Vec3.Z), 0.45)
        val region = Aabb(Vec3(2.0, 0.5, -1.5), Vec3(4.0, 2.5, 1.5))
        val perWalk = listOf(FEW_SPANS, MANY_SPANS).map { spans ->
            val wall = ridgedWall(spans)
            val seed = Vec3(3.45, 1.5, wall.point(wall.parameters(Vec3(3.45, 1.5, 0.0))).z)
            val run = {
                repeat(MARCH_BATCH) {
                    val curve = assertNotNull(branchNear(cylinder, wall, seed, region))
                    assertEquals(true, curve.trace.closed)
                    sink += curve.trace.points.size
                }
            }
            repeat(MARCH_ROUNDS) { run() }
            val before = bean.getThreadAllocatedBytes(threadId)
            run()
            (bean.getThreadAllocatedBytes(threadId) - before) / MARCH_BATCH
        }
        val few = perWalk.first()
        val many = perWalk.last()
        assertTrue(few > 0L)
        assertTrue(many <= few * SAME_WITHIN_PERCENT / PERCENT, "$many bytes on $MANY_SPANS vs $few on $FEW_SPANS spans")
    }

    private var sink = 0.0

    private companion object {
        const val WARM_ROUNDS = 15
        const val TREE_BOXES = 1_000
        const val TREE_QUERIES = 5_000
        const val TREE_BYTES_EACH = 128L

        const val SMALL_BOXES = 16
        const val LARGE_BOXES = 256
        const val PAIR_QUERIES = 2_000
        const val NEAREST_PAIRS_BYTES_EACH = 2_560L

        const val FEW_BOXES = 10
        const val MANY_BOXES = 500
        const val LOCATE_QUERIES = 2_000
        const val LOCATE_BYTES_EACH = 2_048L

        const val FEW_SPANS = 12
        const val MANY_SPANS = 200
        const val MARCH_BATCH = 20
        const val MARCH_ROUNDS = 10

        const val PERCENT = 100
        const val SAME_WITHIN_PERCENT = 130
    }
}
