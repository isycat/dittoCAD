package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Trie
import dittocad.kernel.topology.TrieWork
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossingsOf
import dittocad.kernel.topology.goesRoundTheTube
import dittocad.kernel.topology.partingOf
import dittocad.kernel.topology.tubeTilesOf
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

@Alone
class TrieAndTubeAllocationJvmTest {
    private val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    private fun allocatedBytes(): Long = threadBean.getThreadAllocatedBytes(Thread.currentThread().id)

    private fun tubeSegmentFace(): Face {
        val torus = Torus(Frame.WORLD, 10.0, 2.0)
        fun meridian(u: Double, forward: Boolean): Loop {
            val radial = Vec3(cos(u), sin(u), 0.0)
            val circle = Circle(Frame(radial * 10.0, radial, Vec3.Z), 2.0)
            val seam = Vertex(circle.point(0.0))
            return Loop(listOf(Coedge(Edge(circle, 0.0, TWO_PI, seam, seam), forward)))
        }
        return Face(torus, true, listOf(meridian(0.0, false), meridian(PI / 2, true)), FaceName("tube"))
    }

    @Test
    fun trieGetAndNoOpPutAllocateZeroBytesAndZeroNodes() {
        val keys = Array(1_000) { Any() }
        val values = Array(1_000) { Any() }
        var trie = Trie.empty<Any, Any>()
        for (i in keys.indices) trie = trie.put(keys[i], values[i])

        repeat(20) {
            for (i in keys.indices) {
                assertSame(values[i], trie[keys[i]])
                assertSame(trie, trie.put(keys[i], values[i]))
            }
        }

        val nodes0 = TrieWork.nodes
        val before = allocatedBytes()
        var hits = 0
        repeat(10) {
            for (i in keys.indices) {
                if (trie[keys[i]] === values[i]) hits++
                if (trie.put(keys[i], values[i]) === trie) hits++
            }
        }
        val bytes = allocatedBytes() - before
        val nodes = TrieWork.nodes - nodes0
        assertEquals(20_000, hits)
        assertEquals(0L, nodes, "no-op Trie.put must allocate zero nodes (got $nodes)")
        assertEquals(0L, bytes, "Trie.get and no-op Trie.put must allocate zero bytes (got $bytes)")
    }

    @Test
    fun crossingsOfWithoutSignChangeAllocatesBoundedScalarsAndPreservesTubeTiles() {
        val face = tubeSegmentFace()
        assertTrue(goesRoundTheTube(face), "meridian-bounded torus segment goes round the tube")
        assertTrue(tubeTilesOf(face).isNotEmpty(), "torus segment produces valid tiles")
        assertTrue(partingOf(face)(Vec3(10.0, 0.0, 0.0)) in -2.0..2.0)

        val circle = Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 10.0)
        val start = Vertex(circle.point(0.0))
        val edge = Edge(circle, 0.0, TWO_PI, start, start)
        val offset = { p: Vec3 -> p.z + 5.0 }

        repeat(50) {
            assertTrue(crossingsOf(edge, offset).isEmpty())
            var acc = 0.0
            for (step in 1 until 64) acc += offset(circle.point(TWO_PI * step / 64))
            assertTrue(acc > 0.0)
        }
        val baseBefore = allocatedBytes()
        var acc = 0.0
        repeat(200) {
            for (step in 1 until 64) acc += offset(circle.point(TWO_PI * step / 64))
        }
        val baseBytes = allocatedBytes() - baseBefore
        assertTrue(acc > 0.0)

        val before = allocatedBytes()
        var empty = 0
        repeat(200) {
            if (crossingsOf(edge, offset).isEmpty()) empty++
        }
        val bytes = allocatedBytes() - before
        assertEquals(200, empty)
        val overheadPerCall = (bytes - baseBytes) / 200
        assertTrue(
            overheadPerCall <= 64L,
            "crossingsOf overhead above Circle.point should be <= 64 B/call (got $overheadPerCall B/call)",
        )
    }
}
