package dittocad.kernel

import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.SplineCorners
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SplineCornersTest {
    private val precision = Tolerance.DEFAULT
    private val wall = 0.5
    private val slabs = FaceSlabs(wall, precision)
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)
    private val length = 2.0

    private fun straight(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun side(use: Coedge, way: Vec3, name: String): Face {
        val a = use.startVertex
        val b = use.endVertex
        val c = Vertex(b.position + way)
        val d = Vertex(a.position + way)
        val boundary = Loop(listOf(use, straight(b, c), straight(c, d), straight(d, a)))
        val ends = listOf(use.edge.startVertex.position, use.edge.endVertex.position)
        val net = ends.map { listOf(it - way, it + way) }
        return Face(BSplineSurface(1, 1, knots, knots, net), use.forward, listOf(boundary), FaceName(name))
    }

    private fun sides(at: Vec3): List<Face> {
        val end = at + Vec3.Z * length
        val seam = Edge(BSplineCurve(1, knots, listOf(at, end)), 0.0, 1.0, Vertex(at), Vertex(end))
        return listOf(side(Coedge(seam, false), Vec3.Y, "first"), side(Coedge(seam, true), Vec3.X, "second"))
    }

    @Test
    fun onlyASeamReachedByTheCavityGetsItsCornerWall() {
        val pair = sides(Vec3.ZERO)
        val stock = Body(pair)
        val corners = SplineCorners(wall, precision, stock::facesOn)
        val separated = Body(sides(-(Vec3.X + Vec3.Y) * wall))
        assertTrue(assertNotNull(corners.joins(pair, emptySet(), separated, slabs)).isEmpty())
        assertTrue(assertNotNull(corners.joins(pair, setOf(pair.first().name), stock, slabs)).isEmpty())
    }

    @Test
    fun perpendicularWallsKeepASquareBetweenTheirOffsets() {
        val pair = sides(Vec3.ZERO)
        val stock = Body(pair)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val cavity = Body(sides(Vec3.ZERO) + others)
            var seen = 0
            val corners = SplineCorners(wall, precision) { stock.facesOn(it).also { seen++ } }
            val corner = assertNotNull(corners.joins(pair, emptySet(), cavity, slabs)).single()
            assertNear(wall * wall * length, checkedProperties(corner).volume)
            seen
        }
        assertEquals(listOf(1, 1), counts)
    }
}
