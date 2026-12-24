package dittocad.kernel

import dittocad.kernel.construct.CavityCorners
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CavityCornersTest {
    private val stock = box(1.0, 1.0, 1.0)

    private fun shortened(leaveOne: Boolean): Body {
        val corner = stock.vertices.single { it.position == Vec3.ZERO }
        val incident = stock.edgesEnding(corner)
        val changed = incident.drop(if (leaveOne) 1 else 0).associateWith { edge ->
            val start = edge.startVertex
            val end = edge.endVertex
            val length = (edge.end - edge.start) * LOOSEST_FIT * 2
            val from = if (start === corner) edge.start + length else edge.start
            val to = if (end === corner) edge.end - length else edge.end
            Edge(edge.curve, from, to, start, end)
        }
        return Body(
            stock.faces.map { face ->
                face.withLoops(face.loops.map { loop -> Loop(loop.coedges.map { Coedge(changed[it.edge] ?: it.edge, it.forward) }) })
            },
        )
    }

    @Test
    fun allThreeTrimsReturnToTheCommonPoint() {
        val inner = shortened(leaveOne = false)
        assertTrue(inner.fit > LOOSEST_FIT)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(inner.faces + others)
            var seen = 0
            val corners = CavityCorners(group::edgesEnding) { group.facesOn(it).also { seen++ } }
            val fixed = Body(inner.faces.map { it.withLoops(it.loops.map(corners::adjusted)) })
            assertTrue(fixed.fit <= Tolerance.DEFAULT.linear)
            assertNear(1.0, checkedProperties(fixed).volume)
            seen
        }
        assertEquals(listOf(3, 3), counts)
    }

    @Test
    fun aTrimThatAlreadyMeetsTheCornerIsLeftAlone() {
        val inner = shortened(leaveOne = true)
        val corners = CavityCorners(inner::edgesEnding, inner::facesOn)
        val stayed = Body(inner.faces.map { it.withLoops(it.loops.map(corners::adjusted)) })
        assertEquals(inner.edges, stayed.edges)
    }
}
