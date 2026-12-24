package dittocad.kernel

import dittocad.kernel.construct.CavityCorners
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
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

    private fun halfCone(overrun: Double): Body {
        val rim = Frame(Vec3.Z, Vec3.X, Vec3.Y)
        val left = Vertex(Vec3.Z - Vec3.X)
        val right = Vertex(Vec3.Z + Vec3.X)
        val tip = Vertex(Vec3.X * LOOSEST_FIT)
        val a = Edge(Line(Vec3.ZERO, left.position), -overrun, 1.0, tip, left)
        val b = Edge(Line(Vec3.ZERO, right.position), -overrun, 1.0, tip, right)
        val arc = Edge(Circle(rim, 1.0), 0.0, PI, right, left)
        val base = Edge(Line(left.position, Vec3.X), 0.0, 2.0, left, right)
        val side = Loop(listOf(Coedge(a, true), Coedge(arc, false), Coedge(b, false)))
        val flat = Loop(listOf(Coedge(b, true), Coedge(base, false), Coedge(a, false)))
        val top = Loop(listOf(Coedge(arc, true), Coedge(base, true)))
        return Body(
            listOf(
                Face(Cone(Frame.WORLD, 0.0, 1.0), true, listOf(side), FaceName("side")),
                Face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), true, listOf(flat), FaceName("flat")),
                Face(Plane(rim), true, listOf(top), FaceName("top")),
            ),
        )
    }

    @Test
    fun twoLooseTrimsEndAtTheirCrossingOnBothFaces() {
        val half = halfCone(LOOSEST_FIT * 2.0)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(half.faces + others)
            var seen = 0
            val corners = CavityCorners(group::edgesEnding) { group.facesOn(it).also { seen++ } }
            val fixed = Body(half.faces.map { it.withLoops(it.loops.map(corners::adjusted)) })
            val tip = fixed.vertices.single { it.position.z < 1.0 }
            assertTrue(tip.position.length <= Tolerance.DEFAULT.linear)
            assertEquals(2, fixed.edgesEnding(tip).size)
            assertTrue(fixed.edges.all { it.endGap <= Tolerance.DEFAULT.linear })
            assertTrue(fixed.usesOf.values.all { it.size == 2 })
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun aCrossingBeyondBothTrimsIsLeftAlone() {
        val half = halfCone(-LOOSEST_FIT * 2.0)
        val corners = CavityCorners(half::edgesEnding, half::facesOn)
        val stayed = Body(half.faces.map { it.withLoops(it.loops.map(corners::adjusted)) })
        assertEquals(half.edges, stayed.edges)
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
