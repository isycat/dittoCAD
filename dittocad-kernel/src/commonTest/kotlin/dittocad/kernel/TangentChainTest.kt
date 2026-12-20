package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TangentChainTest {
    private class Reads<T>(private val source: List<T>) : AbstractList<T>() {
        var count = 0
            private set
        override val size: Int get() = source.size

        override fun get(index: Int): T {
            count++
            return source[index]
        }
    }

    @Test
    fun selectingAnArcUsesOnlyItsChainAfterTheBodyIsIndexed() {
        val size = Vec3(40.0, 30.0, 20.0)
        val block = Solids.box(size, "box", Frame.WORLD).orThrow()
        val upright = Blends.edgesBetween(block, FaceName("box.side0"), FaceName("box.side1"))
        val rounded = Blends.fillet(block, upright, 5.0, "round").orThrow()
        val top = FaceName("box.top")
        val arc = checkNotNull(rounded.faceNamed(top)).edges.single { it.curve !is Line }
        val front = Blends.edgesBetween(rounded, top, FaceName("box.side0")).single()
        val right = Blends.edgesBetween(rounded, top, FaceName("box.side1")).single()
        val chain = Blends.tangentEdges(rounded, listOf(arc))
        assertEquals(arc, chain.first())
        assertEquals(setOf(arc, front, right), chain.toSet())
        fun checks(count: Int): Int {
            val others = (1..count).map {
                val frame = Frame.WORLD.copy(origin = Vec3.X * (size.x * 2.0 * it))
                Solids.box(Vec3(1.0, 1.0, 1.0), "remote$it", frame).orThrow()
            }
            val pieces = listOf(rounded) + others
            val faces = Reads(pieces.flatMap(Body::faces))
            val edges = Reads(pieces.flatMap(Body::edges))
            val model = Body(faces, null, Body.Known(edges, pieces.flatMap(Body::vertices)))
            model.facesOn(arc)
            model.edgesEnding(arc.startVertex)
            val indexReads = faces.count + edges.count
            assertTrue(faces.count > 0 && edges.count > 0)
            var visited = 0
            val reached = Blends.tangentEdges(model, listOf(arc)) {
                visited++
                true
            }
            assertEquals(chain, reached)
            assertEquals(listOf(arc, front), Blends.tangentEdges(model, listOf(arc)) { it !== right })
            assertEquals(indexReads, faces.count + edges.count)
            return visited
        }
        val local = checks(10)
        assertTrue(local > 0)
        assertEquals(local, checks(1000))
    }
}
