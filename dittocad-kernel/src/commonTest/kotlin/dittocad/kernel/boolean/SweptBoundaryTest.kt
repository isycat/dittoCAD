package dittocad.kernel.boolean

import dittocad.kernel.assertNear
import dittocad.kernel.box
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SweptBoundaryTest {
    private val linear = listOf(0.0, 0.0, 1.0, 1.0)
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val points = listOf(Vec3.ZERO, Vec3(1.0, 0.0, 1.0), Vec3(2.0, 1.0, 1.0))
    private val rail = BSplineCurve(2, knots, points)
    private val edge = Edge(rail, rail.from, rail.to, Vertex(points.first()), Vertex(points.last()))
    private val way = -Vec3.Z * 2.0
    private val sweep = BSplineSurface(2, 1, knots, linear, points.map { listOf(it, it + way) })
    private val wall = face(sweep, Coedge(edge, true), way, "wall")

    private fun patch(by: Vec3): Face {
        val border = points.asReversed()
        val net = listOf(border, border.map { it + by })
        val surface = BSplineSurface(1, 2, linear, knots.asReversed().map { -it }, net)
        return face(surface, Coedge(edge, false), by, "patch")
    }

    private fun face(surface: BSplineSurface, use: Coedge, by: Vec3, name: String): Face {
        val a = use.startVertex
        val b = use.endVertex
        val c = Vertex(b.position + by)
        val d = Vertex(a.position + by)
        val far = BSplineCurve(2, knots, points.map { it + by })
        val opposite = if (use.forward) Edge(far, 0.0, 1.0, d, c) else Edge(far, 0.0, 1.0, c, d)
        val loop = Loop(listOf(use, straight(b, c), Coedge(opposite, !use.forward), straight(d, a)))
        return Face(surface, use.forward, listOf(loop), FaceName(name))
    }

    private fun straight(a: Vertex, b: Vertex): Coedge {
        val direction = b.position - a.position
        return Coedge(Edge(Line(a.position, direction.normalized()), 0.0, direction.length, a, b), true)
    }

    @Test
    fun aReversedBoundarySeparatesTheTwoPatchesAlongTheWholeSweep() {
        val neighbour = patch(Vec3(1.0, 2.0, -1.0))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(listOf(wall, neighbour) + others)
            var seen = 0
            val curves = group.facesOn(edge).filterNot { it === wall }.mapNotNull {
                seen++
                sweptBoundary(wall, it)
            }
            val shared = curves.single().curves.single()
            assertEquals(rail, shared)
            assertNear(sweep.point(Vec2(0.5, 0.0)), shared.point(0.5))
            assertNear(neighbour.surface.point(Vec2(0.0, -0.5)), shared.point(0.5))
            seen
        }
        assertEquals(listOf(1, 1), counts)
    }

    @Test
    fun sharingAnEdgeDoesNotRuleOutASecondIntersection() {
        val neighbour = patch(Vec3(1.0, 0.5, -1.0))
        val crossing = sweep.point(Vec2(0.75, 0.75))
        assertNear(crossing, neighbour.surface.point(Vec2(1.0, -0.25)))
        assertNull(sweptBoundary(wall, neighbour))
    }
}
