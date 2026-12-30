package dittocad.kernel

import dittocad.kernel.boolean.EdgeRegistry
import dittocad.kernel.boolean.VertexTable
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.Triangulation
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Allocation checks for VertexTable.find, EdgeRegistry.obtain, Triangulation constraint recovery, and FaceMesh.centroid.
 */
@Alone
class RegionAndCurveGarbageJvmTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun vertexTableFindAllocatesNearZeroBytesRegardlessOfTableSize() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val bytesPerFind = listOf(FEW_VERTICES, MANY_VERTICES).map { count ->
            val table = VertexTable(fit)
            val queries = List(count) { i ->
                val p = Vec3((i % 20) * 1.0, ((i / 20) % 20) * 1.0, (i / 400) * 1.0)
                table.at(p)
                p + Vec3(fit.linear * 0.2, 0.0, 0.0)
            }
            val run = {
                repeat(FIND_QUERIES) { k ->
                    val found = table.find(queries[k % queries.size])
                    if (found != null) sink += found.position.x
                }
            }
            repeat(WARM_ROUNDS) { run() }
            val before = bean.getThreadAllocatedBytes(threadId)
            run()
            (bean.getThreadAllocatedBytes(threadId) - before) / FIND_QUERIES
        }
        assertTrue(bytesPerFind.first() <= FIND_BYTES_EACH, "${bytesPerFind.first()} bytes per find on $FEW_VERTICES vertices")
        assertTrue(bytesPerFind.last() <= FIND_BYTES_EACH, "${bytesPerFind.last()} bytes per find on $MANY_VERTICES vertices")
    }

    @Test
    fun edgeRegistryObtainReusesExistingEdgesWithBoundedBytes() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val vertices = VertexTable(fit)
        val registry = EdgeRegistry(fit, fit)
        val ends = List(EDGE_COUNT) { i ->
            val a = vertices.at(Vec3(i * 2.0, 0.0, 0.0))
            val b = vertices.at(Vec3(i * 2.0 + 1.0, 0.0, 0.0))
            val line = Line(a.position, Vec3.X)
            val edge = registry.obtain(line, 0.0, 1.0, a, b)
            Triple(a, b, edge)
        }
        val run = {
            repeat(OBTAIN_QUERIES) { k ->
                val (a, b, whole) = ends[k % ends.size]
                val reused = registry.obtain(whole.curve, 0.0, 1.0, a, b, whole = whole)
                sink += reused.end
            }
        }
        repeat(WARM_ROUNDS) { run() }
        val before = bean.getThreadAllocatedBytes(threadId)
        run()
        val each = (bean.getThreadAllocatedBytes(threadId) - before) / OBTAIN_QUERIES
        assertTrue(each <= OBTAIN_BYTES_EACH, "$each bytes per EdgeRegistry.obtain hit")
    }

    @Test
    fun triangulationConstraintRecoveryAndCentroidStayLean() {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val threadId = Thread.currentThread().id
        val grid = (0..GRID_SIDE).flatMap { i -> (0..GRID_SIDE).map { j -> Vec2(i.toDouble(), j.toDouble()) } }
        val runTri = {
            repeat(TRI_BATCH) {
                val tri = Triangulation(grid)
                val a = tri.indices.getValue(Vec2(1.0, 1.0))
                val b = tri.indices.getValue(Vec2((GRID_SIDE - 1).toDouble(), (GRID_SIDE - 2).toDouble()))
                tri.constrain(a, b)
                sink += tri.liveCorners().size
            }
        }
        repeat(WARM_ROUNDS) { runTri() }
        val beforeTri = bean.getThreadAllocatedBytes(threadId)
        runTri()
        val perTri = (bean.getThreadAllocatedBytes(threadId) - beforeTri) / TRI_BATCH
        assertTrue(perTri <= TRI_BYTES_EACH, "$perTri bytes per constrained grid triangulation")

        val cyl = Solids.cylinder(5.0, 10.0, "cyl").orThrow()
        val mesh = Tessellator(chordTolerance = 0.005).mesh(cyl).orThrow()
        val wall = mesh.faces.single { it.face.name.value == "cyl.side0" }
        val triCount = wall.triangles.size / 3
        val runCentroid = {
            repeat(CENTROID_BATCH) {
                val fresh = wall.keptFor(wall.face)
                sink += fresh.centroid?.x ?: 0.0
            }
        }
        repeat(WARM_ROUNDS) { runCentroid() }
        val beforeCentroid = bean.getThreadAllocatedBytes(threadId)
        runCentroid()
        val bytesPerTriangle = (bean.getThreadAllocatedBytes(threadId) - beforeCentroid) / (CENTROID_BATCH * triCount)
        assertTrue(bytesPerTriangle <= CENTROID_BYTES_PER_TRI, "$bytesPerTriangle bytes per triangle in FaceMesh.centroid")
    }

    private var sink = 0.0

    private companion object {
        const val WARM_ROUNDS = 15
        const val FEW_VERTICES = 20
        const val MANY_VERTICES = 1_000
        const val FIND_QUERIES = 10_000
        const val FIND_BYTES_EACH = 16L

        const val EDGE_COUNT = 200
        const val OBTAIN_QUERIES = 10_000
        const val OBTAIN_BYTES_EACH = 256L

        const val GRID_SIDE = 10
        const val TRI_BATCH = 50
        const val TRI_BYTES_EACH = 200_000L

        const val CENTROID_BATCH = 200
        const val CENTROID_BYTES_PER_TRI = 192L
    }
}
