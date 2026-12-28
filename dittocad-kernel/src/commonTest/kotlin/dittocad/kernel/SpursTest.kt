package dittocad.kernel

import dittocad.kernel.construct.withoutSpurs
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** An edge a face's outline runs out along and straight back bounds nothing, and is taken out of it. */
class SpursTest {
    private val block = box(10.0, 10.0, 10.0)

    /** [block] with an edge run out from a corner of its first face to the middle of it and back, put in at [at] of its outline. */
    private fun spurred(at: Int): Body {
        val face = block.faces.first()
        val uses = face.loops.single().coedges
        val from = uses[at % uses.size].startVertex
        val to = Vertex(uses.map { it.startVertex.position }.fold(Vec3.ZERO) { sum, corner -> sum + corner / uses.size.toDouble() })
        val along = to.position - from.position
        val spur = Coedge(Edge(Line(from.position, along.normalized()), 0.0, along.length, from, to), true)
        val outline = uses.take(at) + spur + spur.reversed() + uses.drop(at)
        return Body(block.faces.map { if (it === face) face.withLoops(listOf(Loop(outline))) else it }, block.motion)
    }

    @Test
    fun aSpurAnywhereOnAnOutlineIsTakenOut() {
        for (at in 0..4) {
            val spurred = spurred(at)
            assertEquals(block.edges.size + 1, spurred.edges.size)
            assertEquals(block.edges.size, spurred.withoutSpurs(block).edges.size, "spur at $at")
        }
    }

    @Test
    fun aSpurClosingTheOutlineOnItselfIsTakenOut() {
        val body = spurred(1)
        val face = body.faces.first()
        val uses = face.loops.single().coedges
        val turned = face.withLoops(listOf(Loop(uses.drop(2) + uses.take(2))))
        val round = Body(body.faces.map { if (it === face) turned else it }, body.motion)
        assertEquals(block.edges.size, round.withoutSpurs(block).edges.size)
    }

    @Test
    fun aBodyWithoutSpursIsItself() = assertSame(block, block.withoutSpurs(spurred(0)))
}
