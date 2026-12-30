package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Collapse
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.rejoinedEdges
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.TrieWork
import dittocad.kernel.topology.facesSince
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CollapseReuseTest {
    @Test
    fun aBoxRoundAlsoRejoinsTheEdgesItsEndsShorten() {
        val stock = Solids.box(Vec3(5.0, 4.0, 3.0), "box").orThrow()
        val body = Blends.fillet(stock, listOf(stock.edges.first()), 0.5, "round").orThrow()
        val round = body.faces.single { it.surface is Cylinder }
        val shut = setOf(round)
        val closed = Collapse(body, shut, Tolerance.DEFAULT.linear).result()
        val rejoined = closed.rejoinedEdges(body, shut)
        val known = body.edges.toSet() - round.edges.toSet()
        assertTrue(rejoined.any { it !in body.edges })
        assertEquals(closed.edges.filterNot { it in known }.toSet(), rejoined)
    }

    @Test
    fun closingARimRebuildsOnlyTheWallsBesideIt() {
        val stock = Solids.cylinder(12.0, 6.0, "ring").orThrow()
        val top = stock.edges.maxBy { it.midpoint.z }
        val radius = 0.5
        val rounded = Blends.fillet(stock, listOf(top), radius, "rim").orThrow()
        val rim = rounded.faces.single { it.surface is Torus }
        val fit = Tolerance.DEFAULT
        fun work(count: Int): Triple<Int, Long, Long> {
            val others = List(count) { index ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", Frame(Vec3.X * (20.0 + index * 2.0), Vec3.X, Vec3.Y)).orThrow()
            }.flatMap { it.faces }
            val body = Body(rounded.faces + others)
            fun close() = Collapse(body, setOf(rim), fit.linear).result()
            // The first pass builds the stock's indexes. A second closure carries them.
            close()
            val before = TrieWork.entries
            val closed = close()
            val writes = TrieWork.entries - before
            val beforeReads = FaceReads.faces
            val rejoined = closed.rejoinedEdges(body, setOf(rim))
            val reads = FaceReads.faces - beforeReads
            assertTrue(reads > 0)
            assertTrue(rejoined.any { it in rim.edges })
            val known = body.edges.toSet() - rim.edges.toSet()
            assertEquals(closed.edges.filterNot { it in known }.toSet(), rejoined)
            val fresh = closed.facesSince(body)
            assertTrue(writes > 0)
            assertTrue(fresh.isNotEmpty())
            assertTrue(closed.usesOf.values.all { it.size == 2 && it.first().second.forward != it.last().second.forward })
            val moved = Shells.moveFace(body, rim.name, radius).orThrow()
            assertNull(moved.faceNamed(rim.name))
            assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), fit))
            others.forEach { face ->
                assertSame(face, closed.faceCalled(face.name))
                assertSame(face, moved.faceCalled(face.name))
            }
            val ring = Body(moved.faces.take(stock.faces.size))
            assertEquals(stock.properties.volume, ring.properties.volume, stock.properties.area * fit.linear)
            return Triple(fresh.size, writes, reads)
        }
        assertEquals(work(10), work(1_000))
    }
}
