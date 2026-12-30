package dittocad.kernel.math

import dittocad.kernel.Alone
import dittocad.kernel.geometry.Scan
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

@Alone
class ProjectedBoxesJvmTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Test
    fun thePackedProjectionKeepsTheSamePlaneContactsInOrder() {
        val boxes = List(1_000) { i ->
            val corner = Vec3(i * 0.1, (i % 7).toDouble(), (i % 11).toDouble())
            Aabb(corner, corner + Vec3(0.5, 0.25, 0.125))
        }
        val lows = boxes.flatMap { listOf(it.minX, it.minY, it.minZ) }.toDoubleArray()
        val highs = boxes.flatMap { listOf(it.maxX, it.maxY, it.maxZ) }.toDoubleArray()
        val trees = listOf(BoxTree(emptyList()), BoxTree(boxes), floatBoxTree(lows, highs))
        val normals = listOf(Vec3.X, Vec3.Z, Vec3(-1.0, 3.0, -2.0).normalized())
        for (tree in trees) {
            for (normal in normals) compareProjections(tree, normal)
        }
    }

    private fun compareProjections(tree: BoxTree, normal: Vec3) {
        val margin = 0.125
        val reach = 0.25
        val scan = Scan(Vec3(0.625, 2.0, 0.25), normal, Vec3.Y, null) { Vec3.Y * it }
        val edges = tree.where { !scan.clears(it, margin) }
        val chords = tree.where { box ->
            val half = box.size * 0.5
            val across = abs(normal.x) * half.x + abs(normal.y) * half.y + abs(normal.z) * half.z
            abs(scan.offset(box.center)) <= across + reach + margin
        }
        assertEquals(edges, tree.whereProjected(normal) { x, y, z, width -> !(abs(scan.offset(x, y, z)) > width + margin) })
        assertEquals(chords, tree.whereProjected(normal) { x, y, z, width -> abs(scan.offset(x, y, z)) <= width + reach + margin })
    }

    @Test
    fun askingEveryNodeAndItemMakesOnlyTheSameSearchObjects() {
        val small = straddling(10)
        val large = straddling(1_000)
        val near = ProjectionTest { _, _, z, width -> abs(z) <= width }
        repeat(1_000) {
            small.whereProjected(Vec3.Z, near)
            large.whereProjected(Vec3.Z, near)
        }
        assertEquals(bytes(small, near), bytes(large, near))
    }

    // Every node straddles the plane, every box misses, and neither search stores any hits.
    private fun straddling(count: Int): BoxTree {
        val tree = BoxTree(
            List(count) { i ->
                val x = i.toDouble()
                val z = if (i % 2 == 0) -1.0 else 1.0
                Aabb(x, 0.0, z, x, 0.0, z)
            },
        )
        var read = 0
        val hits = tree.whereProjected(Vec3.Z) { _, _, z, width ->
            read++
            abs(z) <= width
        }
        assertEquals(emptyList(), hits)
        assertEquals(count + tree.nodeCount, read)
        return tree
    }

    private fun bytes(tree: BoxTree, near: ProjectionTest): Long = (1..10).minOf {
        val before = threads.currentThreadAllocatedBytes
        val hits = tree.whereProjected(Vec3.Z, near)
        val bytes = threads.currentThreadAllocatedBytes - before
        assertEquals(emptyList(), hits)
        bytes
    }
}
