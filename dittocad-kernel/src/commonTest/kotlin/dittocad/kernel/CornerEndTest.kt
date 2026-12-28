package dittocad.kernel

import dittocad.kernel.construct.CornerSplits
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CornerEndTest {
    @Test
    fun aPlaneContinuingAlongAnEdgeDoesNotBringItsFaceToTheEnd() {
        val size = Vec3(1.0, 1.0, 1.0)
        val box = Solids.box(size, "base").orThrow()
        val end = box.facesAt.keys.single { it.position.distanceTo(Vec3.ZERO) == 0.0 }
        val sides = box.facesAt.getValue(end).filter { it.surface.signedDistance(Vec3.X) == 0.0 }
        assertEquals(2, sides.size)
        for (count in listOf(10, 1000)) {
            val others = List(count) { i ->
                val origin = Vec3(2.0 * (i + 1), 0.0, 0.0)
                Solids.box(size, "other$i", Frame(origin, Vec3.X, Vec3.Y)).orThrow()
            }
            val remote = others.first().faces.first { face ->
                listOf(Vec3.ZERO, Vec3.X).all { face.surface.signedDistance(it) == 0.0 }
            }
            val index = box.facesAt.toMutableMap()
            others.forEach { index.putAll(it.facesAt) }
            val reads = mutableListOf<Vertex>()
            val counted = object : Map<Vertex, List<Face>> by index {
                override fun get(key: Vertex): List<Face>? = index[key].also { reads += key }
            }
            assertFalse(CornerSplits.meetAt(counted, sides + remote, end, Vec3.X, Tolerance.DEFAULT))
            assertTrue(CornerSplits.meetAt(counted, box.facesAt.getValue(end), end, end.position, Tolerance.DEFAULT))
            assertFalse(CornerSplits.meetAt(counted, box.facesAt.getValue(end), end, Vec3.X, Tolerance.DEFAULT))
            assertEquals(listOf(end, end, end), reads)
        }
    }
}
