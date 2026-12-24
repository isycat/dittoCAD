package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.ToothPocket
import dittocad.kernel.construct.ToothRim
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ToothPocketTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    @Test
    fun onlyAThinCrestLiesEntirelyWithinTheSideWalls() {
        val narrow = wedge(PI / 40)
        val wide = wedge(PI / 4, -Vec3.X)
        val broad = crest(wide)
        assertFalse(ToothPocket(wide, wall, fit).covered(broad))
        val tip = crest(narrow)
        val checks = listOf(10, 1000).map { count ->
            val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val group = Body(narrow.faces + wide.faces + rest)
            var seen = 0
            val pockets = ToothPocket(group, wall, fit) { edge -> group.facesOn(edge).also { seen++ } }
            assertTrue(pockets.covered(tip))
            assertEquals(4, seen)
            val groupWithWideTip = listOf(listOf(tip, broad))
            assertSame(group, pockets.replace(group, groupWithWideTip, emptySet(), null))
            assertNull(pockets.replace(group, groupWithWideTip, emptySet(), tip))
            seen
        }
        assertEquals(checks.first(), checks.last())
    }

    @Test
    fun aTaperWithoutAShelfDoesNotOpenAnyPocket() {
        val stock = wedge(PI / 40)
        val cap = stock.faces.single { it.surface is Cone && !it.forward }
        val checks = listOf(10, 1000).map { count ->
            val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val group = Body(stock.faces + rest)
            var seen = 0
            val pockets = ToothPocket(group, wall, fit) { edge -> group.facesOn(edge).also { seen++ } }
            assertNull(pockets.opened(cap) { error("Closing the stock requires a shelf") })
            assertTrue(seen > 0)
            seen
        }
        assertEquals(checks.first(), checks.last())
    }

    @Test
    fun bothUsesOfTheRimShareTheTwoSurvivingArcs() {
        val profile = Profile.polygon(listOf(Vec2(1.0, 0.0), Vec2(2.0, 0.0), Vec2(1.0, 1.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val stock = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, PI / 4, "rim").orThrow()
        val taper = stock.faces.single { it.surface is Cone }
        val end = stock.faces.single { it.surface is Plane && it.edges.any { edge -> edge.curve is Circle } }
        fun flipped(face: Face) = Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name)
        assertOpening(end, taper)
        assertOpening(flipped(end), flipped(taper))
    }

    private fun assertOpening(end: Face, taper: Face) {
        val arc = end.loops.single().coedges.single { it.edge in taper.edges }
        val curve = arc.edge.curve as Circle
        val step = (arc.endParameter - arc.startParameter) / 3
        val d = Vertex(curve.point(arc.startParameter + step))
        val e = Vertex(curve.point(arc.endParameter - step))
        val c = Vertex(arc.edge.midpoint * 0.75)
        assertNull(ToothRim.split(arc, e, d, fit))
        assertNull(ToothRim.split(arc, c, e, fit))
        val rim = assertNotNull(ToothRim.split(arc, d, e, fit))
        val front = rim.front(end, line(d, c), line(c, e))
        val shelf = rim.shelf(taper)
        val shared = front.edges.filter { it in shelf.edges }
        assertEquals(2, shared.size)
        assertTrue(shared.all { it.curve === curve })
        assertTrue(rim.middle.edge in shelf.edges)
        assertFalse(rim.middle.edge in front.edges)
        assertSame(d, rim.middle.startVertex)
        assertSame(e, rim.middle.endVertex)
        listOf(front, shelf).forEach { face ->
            val loop = face.loops.single().coedges
            (loop + loop.first()).zipWithNext { a, b -> assertSame(a.endVertex, b.startVertex) }
        }
    }

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun crest(stock: Body) = stock.faces.single { face ->
        val cone = face.surface as? Cone
        cone != null && abs(cone.slope) < 1.0
    }

    private fun wedge(sweep: Double, x: Vec3 = Vec3.X): Body {
        val points = listOf(Vec2(1.0, -1.0), Vec2(5.0, 0.0), Vec2(4.0, 3.0), Vec2(1.0, 2.0))
        val frame = Frame(Vec3.ZERO, x, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val name = if (x == Vec3.X) "near" else "far"
        val stock = Solids.revolve(Profile.polygon(points), frame, axis, sweep, name).orThrow()
        return Body(stock.faces.map(::splineSide))
    }

    private fun splineSide(face: Face): Face {
        val plane = face.surface as? Plane ?: return face
        if (abs(plane.frame.z.z) > fit.angular) return face
        val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map(plane::parameters)
        val u = corners.map { it.x }
        val v = corners.map { it.y }
        val net = listOf(u.min(), u.max()).map { x -> listOf(v.min(), v.max()).map { y -> plane.point(Vec2(x, y)) } }
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        return Face(BSplineSurface(1, 1, knots, knots, net), face.forward, face.loops, face.name)
    }
}
