package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.NarrowCrest
import dittocad.kernel.blend.Section
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NarrowCrestTest {
    private val stock = TaperedSector()
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val edge = stock.left.cut.edge

    @Test
    fun chamferConsumesTheEntireNarrowCrest() {
        val before = checkedProperties(stock.body).volume
        val made = Blends.chamfer(stock.body, listOf(edge), distance, "cut").orThrow()
        assertSame(stock.body.answers, made.descent?.from)
        assertSame(stock.bore, made.faceCalled(stock.bore.name))
        assertEquals(stock.body.faces.size, made.faces.size)
        assertNull(made.faceCalled(stock.crest.name))
        val bevel = made.faces.single { it.surface is Ruled }
        val wall = assertNotNull(made.faceCalled(stock.wall.name))
        val contact = bevel.edges.single { it in wall.edges }
        val inset = distance * hypot(1.0, stock.slope)
        listOf(contact.startVertex, contact.endVertex).forEach {
            val p = it.position
            assertEquals(stock.radius + p.z * stock.slope - inset, p.x, tolerance.linear)
            assertEquals(0.0, p.y, tolerance.linear)
        }
        val after = checkedProperties(made).volume
        val mirror = Blends.chamfer(stock.body, listOf(stock.right.cut.edge), distance, "cut").orThrow()
        assertTrue(after < before)
        assertEquals(after, checkedProperties(mirror).volume, tolerance.linear)
    }

    @Test
    fun aSmallerSetbackLeavesTheCrestInPlace() {
        assertNull(NarrowCrest(stock.body, edge, tolerance).made(Section.Flat(distance / 2), "short"))
    }

    @Test
    fun unequalSetbacksDoNotUseTheEvenSection() {
        val cut = NarrowCrest(stock.body, edge, tolerance)
        assertNull(cut.made(Section.Flat(distance, distance / 2), "uneven"))
        assertNull(cut.made(Section.Flat(distance / 2, distance), "uneven"))
    }

    @Test
    fun removingTheCrestVisitsOnlyTheSameCorners() {
        fun work(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.body.faces + others.flatMap { it.faces })
            var reads = 0
            val cut = NarrowCrest(group, edge, tolerance) { vertex -> group.edgesEnding(vertex).also { reads++ } }
            val made = assertNotNull(cut.made(Section.Flat(distance), "cut"))
            val distant = others.last().faces.last()
            assertSame(distant, made.faceCalled(distant.name))
            return reads
        }
        val count = work(10)
        assertTrue(count > 0)
        assertEquals(count, work(1000))
    }
}

private class TaperedSector {
    val radius = 5.0
    val slope = -0.5
    private val inner = 2.0
    private val height = 2.0
    private val angle = 0.08

    private fun line(a: Vertex, b: Vertex): Coedge {
        val span = b.position - a.position
        return Coedge(Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b), true)
    }

    private fun level(h: Double) = Frame.WORLD.copy(origin = Vec3.Z * h)

    private fun arc(a: Vertex, b: Vertex): Coedge {
        val circle = Circle(level(a.position.z), Frame.WORLD.offAxis(a.position))
        return Coedge(Edge(circle, 0.0, angle, a, b), true)
    }

    inner class Side(theta: Double) {
        private val radial = Vec3(cos(theta), sin(theta), 0.0)
        private fun point(r: Double, h: Double) = radial * r + Vec3.Z * h

        val base = Vertex(point(inner, 0.0))
        val wide = Vertex(point(radius, 0.0))
        val tip = Vertex(point(radius + height * slope, height))
        val neck = Vertex(point(inner, height))
        val foot = line(base, wide)
        val cut = line(wide, tip)
        val over = line(tip, neck)
        val returnEdge = line(neck, base)

        fun face(forward: Boolean, label: String): Face {
            val knots = listOf(0.0, 0.0, 1.0, 1.0)
            val net = listOf(inner, radius).map { r -> listOf(point(r, 0.0), point(r, height)) }
            val surface = BSplineSurface(1, 1, knots, knots, net)
            val loop = Loop(listOf(foot, cut, over, returnEdge))
            return Face(surface, forward, listOf(if (forward) loop else loop.reversed()), FaceName(label))
        }
    }

    val left = Side(0.0)
    val right = Side(angle)
    val wall = left.face(true, "left")
    private val end = right.face(false, "right")
    private val low = arc(left.wide, right.wide)
    private val high = arc(left.tip, right.tip)
    private val upper = arc(left.neck, right.neck)
    private val lower = arc(left.base, right.base)
    private val outer = Loop(listOf(low, right.cut, high.reversed(), left.cut.reversed()))
    private val innerLoop = Loop(listOf(upper, right.returnEdge, lower.reversed(), left.returnEdge.reversed()))
    private val cap = Loop(listOf(high, right.over, upper.reversed(), left.over.reversed()))
    private val seat = Loop(listOf(low.reversed(), left.foot.reversed(), lower, right.foot))
    val crest = Face(Cone(Frame.WORLD, radius, slope), true, listOf(outer), FaceName("crest"))
    val bore = Face(Cylinder(Frame.WORLD, inner), false, listOf(innerLoop), FaceName("bore"))
    private val top = Face(Plane(level(height)), true, listOf(cap), FaceName("top"))
    private val bottom = Face(Plane(Frame.WORLD), false, listOf(seat), FaceName("foot"))
    val body = Body(listOf(crest, wall, end, top, bottom, bore))
}
