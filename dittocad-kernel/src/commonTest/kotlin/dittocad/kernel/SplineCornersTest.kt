package dittocad.kernel

import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.SplineCorners
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.PI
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

    private fun bore(seam: Coedge): Face {
        val frame = Frame(Vec3.Y, -Vec3.Y, Vec3.X)
        val height = Vec3.Z * length
        val low = Vertex(Vec3.X + Vec3.Y)
        val high = Vertex(low.position + height)
        val bottom = Edge(Circle(frame, 1.0), 0.0, PI / 2, seam.startVertex, low)
        val top = Edge(Circle(frame.copy(origin = frame.origin + height), 1.0), 0.0, PI / 2, seam.endVertex, high)
        val loop = Loop(listOf(seam, Coedge(top, true), straight(high, low), Coedge(bottom, false)))
        return Face(Cylinder(frame, 1.0), false, listOf(loop), FaceName("bore"))
    }

    @Test
    fun aFiniteSplineEndKeepsTheWallAllTheWayToTheBore() {
        val seam = straight(Vertex(Vec3.ZERO), Vertex(Vec3.Z * length))
        val bound = side(seam.reversed(), Vec3.Y, "flank")
        val rows = listOf(Vec3.ZERO, Vec3.Y * 0.5, Vec3.Y).map { listOf(it, it + Vec3.Z * length) }
        val spline = BSplineSurface(2, 1, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), knots, rows)
        val flank = Face(spline, true, bound.loops, bound.name)
        val stock = Body(listOf(flank, bore(seam)))
        val ends = listOf(seam to -Vec3.X, seam.reversed() to -Vec3.Y).map { (use, way) ->
            val face = side(use, way, "end${use.forward}")
            val plane = Plane(Frame(Vec3.ZERO, way, Vec3.Z))
            Face(plane, use.forward, face.loops, face.name)
        }
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val cavity = Body(ends + others)
            var seen = 0
            val corners = SplineCorners(wall, precision) { stock.facesOn(it).also { seen++ } }
            val tool = assertNotNull(corners.joins(listOf(flank), emptySet(), cavity, slabs)).single()
            checkedProperties(tool)
            val arc = tool.faces.single { it.surface is Cylinder }.surface as Cylinder
            assertNear(wall, arc.radius)
            assertNear(0.0, arc.frame.offAxis(seam.edge.midpoint))
            assertEquals(Containment.INSIDE, tool.locate(Vec3(-0.3, -0.3, 1.0), precision))
            assertEquals(Containment.OUTSIDE, tool.locate(Vec3(-0.4, -0.4, 1.0), precision))
            seen
        }
        assertEquals(listOf(2, 2), counts)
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
    fun aSeamWhoseWedgeLostItsTipStillGetsItsCornerWall() {
        val pair = sides(Vec3.ZERO)
        val corners = SplineCorners(wall, precision, Body(pair)::facesOn)
        val cavity = Body(sides(-(Vec3.X + Vec3.Y) * (wall / 4)))
        val corner = assertNotNull(corners.left(pair, emptySet(), cavity, slabs)).single()
        assertNear(wall * wall * length, checkedProperties(corner).volume)
    }

    /** A prism of the L-shaped [outline], its wall [curved] written as a B-spline face that ends on a B-spline seam at [bend]. */
    private fun bentPrism(outline: List<Vec3>, height: Double, curved: Int, bend: Int): Body {
        val (low, high) = listOf(Vec3.ZERO, Vec3.Z * height).map { up -> outline.map { Vertex(it + up) } }
        val next = outline.indices.map { (it + 1) % outline.size }
        val rises = outline.indices.map { k ->
            val seam = BSplineCurve(1, knots, listOf(low[k].position, high[k].position))
            if (k == bend) Edge(seam, 0.0, 1.0, low[k], high[k]) else straight(low[k], high[k]).edge
        }
        val (floor, roof) = listOf(low, high).map { ring -> outline.indices.map { straight(ring[it], ring[next[it]]) } }
        val walls = outline.indices.map { k ->
            val along = (outline[next[k]] - outline[k]).normalized()
            val net = listOf(k, next[k]).map { listOf(low[it].position, high[it].position) }
            val flat = Plane(Frame(outline[k], along, Vec3.Z))
            val uses = listOf(floor[k], Coedge(rises[next[k]], true), roof[k].reversed(), Coedge(rises[k], false))
            Face(if (k == curved) BSplineSurface(1, 1, knots, knots, net) else flat, true, listOf(Loop(uses)), FaceName("wall$k"))
        }
        val under = floor.map { it.reversed() }.reversed()
        val base = Face(Plane(Frame(Vec3.ZERO, Vec3.X, -Vec3.Y)), true, listOf(Loop(under)), FaceName("floor"))
        val lid = Face(Plane(Frame(Vec3.Z * height, Vec3.X, Vec3.Y)), true, listOf(Loop(roof)), FaceName("roof"))
        return Body(walls + base + lid)
    }

    @Test
    fun aSplineWallMeetsAFlatOneInAFullCorner() {
        val long = 10.0
        val short = 5.0
        val height = 6.0
        val outline = listOf(0.0 to 0.0, long to 0.0, long to short, short to short, short to long, 0.0 to long)
            .map { (x, y) -> Vec3(x, y, 0.0) }
        val part = bentPrism(outline, height, curved = 3, bend = 3)
        val before = checkedProperties(part).volume
        assertNear((long * long - (long - short) * (long - short)) * height, before)
        val shell = assertNotNull(DeMorganShell.hollow(part, wall, emptySet(), "inside", precision))
        val room = (long - 2 * wall) * (long - 2 * wall) - (long - short) * (long - short)
        assertNear(before - room * (height - 2 * wall), checkedProperties(shell).volume)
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
