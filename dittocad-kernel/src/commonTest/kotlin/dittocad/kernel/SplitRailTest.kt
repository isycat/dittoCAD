package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Collapse
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SplitRailTest {
    private fun split(body: Body, rail: Edge): Body {
        val cut = (rail.start + rail.end) / 2
        val at = Vertex(rail.curve.point(cut))
        val first = Edge(rail.curve, rail.start, cut, rail.startVertex, at)
        val second = Edge(rail.curve, cut, rail.end, at, rail.endVertex)
        val pieces = listOf(Coedge(first, true), Coedge(second, true))
        val back = listOf(Coedge(second, false), Coedge(first, false))
        return Body(
            body.faces.map { face ->
                if (rail !in face.edges) return@map face
                face.withLoops(
                    face.loops.map { loop ->
                        val uses = loop.coedges.flatMap {
                            when {
                                it.edge !== rail -> listOf(it)
                                it.forward -> pieces
                                else -> back
                            }
                        }
                        Loop(uses)
                    },
                )
            },
        )
    }

    @Test
    fun aSplitOnEitherRailLeavesOneSharpEdgeWhenTheFilletCloses() {
        val block = box(10.0, 8.0, 6.0)
        val rounded = Blends.fillet(block, listOf(block.edges.first()), 1.0, "round").orThrow()
        val round = rounded.faces.single { it.surface is Cylinder }
        val rails = round.edges.filter { it.curve is Line }
        assertEquals(2, rails.size)
        rails.forEach { rail ->
            val file = split(rounded, rail)
            val picked = file.faces.single { it.name == round.name }
            val sharp = Collapse(file, setOf(picked), Tolerance.DEFAULT.linear).result()
            assertEquals(block.edges.size, sharp.edges.size)
            assertEquals(block.vertices.size, sharp.vertices.size)
            assertTrue(sharp.usesOf.values.all { it.size == 2 && it.first().second.forward != it.last().second.forward })
            val healed = Rounds.remove(file, setOf(round.name)).orThrow()
            assertEquals(block.faces.map { it.name }.toSet(), healed.faces.map { it.name }.toSet())
            assertNear(block.properties.volume, checkedProperties(healed).volume)
        }
    }
}
