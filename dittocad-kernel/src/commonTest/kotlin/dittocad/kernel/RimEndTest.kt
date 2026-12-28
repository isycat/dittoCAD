package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.trimmedRims
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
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
import kotlin.test.assertTrue

class RimEndTest {
    private val plane = Frame(Vec3(0.0, -6.0, 0.0), Vec3.X, (Vec3.Y + Vec3.Z).normalized())
    private val tool = Solids.box(Vec3(12.0, 24.0, 12.0), "tool", plane).orThrow()
    private val cut = Booleans.intersect(cylinder(3.0, 12.0), tool).orThrow()
    private val wall = cut.faces.single { it.surface is Cylinder }
    private val arc = wall.edges.single { it.curve is Ellipse }
    private val pick = setOf(wall.name)

    private fun overrun(start: Boolean): Body {
        val corner = if (start) arc.startVertex else arc.endVertex
        val from = if (start) arc.start - 0.001 else arc.start
        val to = if (start) arc.end else arc.end + 0.001
        val beyond = arc.curve.point(if (start) from else to)
        val middle = Vertex((corner.position + beyond) / 2.0)
        val ends = cut.edgesEnding(corner).associateWith { edge ->
            val a = if (edge.startVertex === corner) middle else edge.startVertex
            val b = if (edge.endVertex === corner) middle else edge.endVertex
            if (edge === arc) Edge(edge.curve, from, to, a, b) else Edge(edge.curve, edge.start, edge.end, a, b)
        }
        return Body(
            cut.faces.map { face ->
                face.withLoops(face.loops.map { loop -> Loop(loop.coedges.map { Coedge(ends[it.edge] ?: it.edge, it.forward) }) })
            },
        )
    }

    @Test
    fun bothEndsMeetTheOtherTwoEdgesOfTheCut() {
        assertSame(cut, cut.trimmedRims(pick, Tolerance.DEFAULT))
        for (start in listOf(true, false)) {
            val part = overrun(start)
            assertTrue(part.fit > Tolerance.DEFAULT.linear)
            val made = part.trimmedRims(pick, Tolerance.DEFAULT)
            assertTrue(made.fit < Tolerance.DEFAULT.linear)
            assertSolid(made, cut.properties.volume, cut.properties.area, cut.faces.size)
        }
    }

    @Test
    fun onlyTheFacesAtTheOverrunAreRebuilt() {
        val part = overrun(true)
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (20.0 * it), "box$it").faces }
            val combined = Body(part.faces + boxes)
            val made = combined.trimmedRims(pick, Tolerance.DEFAULT)
            assertTrue(made.fit < Tolerance.DEFAULT.linear)
            assertEquals(3, combined.faces.count { made.faceOfName(it.name) !== it })
        }
    }
}
