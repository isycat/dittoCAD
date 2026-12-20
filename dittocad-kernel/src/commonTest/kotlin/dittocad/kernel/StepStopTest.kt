package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.StepStop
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
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StepStopTest {
    private val stock = SteppedCollar()
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT

    @Test
    fun fillCrossesBothEdgesOfTheLedge() {
        val before = checkedProperties(stock.body).volume
        val made = Blends.chamfer(stock.body, listOf(stock.left), distance, "fill").orThrow()
        assertSame(stock.body.answers, made.descent?.from)
        val bevel = made.faces.single { it.surface is Ruled }
        assertEquals(6, bevel.edges.size)
        val lid = assertNotNull(made.faceCalled(stock.lid.name))
        val across = lid.edges.single { it in bevel.edges }
        val radii = listOf(across.startVertex, across.endVertex).map { Frame.WORLD.offAxis(it.position) }.sorted()
        assertEquals(stock.inner, radii.first(), tolerance.linear)
        assertEquals(stock.radius, radii.last(), tolerance.linear)
        val height = bevel.edges.flatMap { listOf(it.startVertex, it.endVertex) }.maxOf { it.position.z }
        val rise = distance * sqrt(1.0 + stock.slope * stock.slope) / (stock.taper + stock.slope)
        assertEquals(stock.high + rise, height, tolerance.linear)
        val added = checkedProperties(made).volume - before
        val mirror = Blends.chamfer(stock.body, listOf(stock.right), distance, "fill").orThrow()
        assertTrue(added > 0.0)
        assertEquals(added, checkedProperties(mirror).volume - before, tolerance.linear)
    }

    @Test
    fun aCutThatStopsOnTheCylinderDoesNotCrossTheLedge() {
        assertNull(StepStop(stock.body, stock.left, tolerance).cut((stock.radius - stock.inner) / 2, "short"))
    }

    @Test
    fun theSecondStepDoesNotSearchOtherParts() {
        fun turns(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.body.faces + others.flatMap { it.faces })
            val before = BlendWork.turns
            val made = Blends.chamfer(group, listOf(stock.left), distance, "fill").orThrow()
            val distant = others.last().faces.last()
            assertSame(distant, made.faceCalled(distant.name))
            return BlendWork.turns - before
        }
        val count = turns(10)
        assertTrue(count > 0)
        assertEquals(count, turns(1000))
    }
}

private class SteppedCollar {
    val radius = 4.0
    val high = 1.0
    val slope = 0.25
    val taper = 2.0
    val inner = radius - high * slope
    private val low = -2.0
    private val base = radius - low * slope
    private val outer = 7.0
    private val top = high + (outer - inner) / taper

    private fun level(z: Double) = Frame.WORLD.copy(origin = Vec3.Z * z)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private inner class Side(val radial: Vec3) {
        private fun point(r: Double, z: Double) = radial * r + Vec3.Z * z

        val foot = Vertex(point(base, low))
        val neck = Vertex(point(radius, 0.0))
        val lip = Vertex(point(radius, high))
        val root = Vertex(point(inner, high))
        val peak = Vertex(point(outer, top))
        val toe = Vertex(point(outer, low))
        val rise = line(foot, neck)
        val up = line(neck, lip)
        val over = line(lip, root)
        val out = line(root, peak)
        val down = line(peak, toe)
        val back = line(toe, foot)

        fun face(forward: Boolean, label: String): Face {
            val knots = listOf(0.0, 0.0, 1.0, 1.0)
            val net = listOf(inner, outer).map { r -> listOf(point(r, low), point(r, top)) }
            val sheet = BSplineSurface(1, 1, knots, knots, net)
            val loop = Loop(listOf(rise, up, over, out, down, back))
            return Face(sheet, forward, listOf(if (forward) loop.reversed() else loop), FaceName(label))
        }
    }

    private fun arc(a: Vertex, b: Vertex): Coedge {
        val angle = if (a.position.x > 0.0) 0.0 else PI
        val circle = Circle(level(a.position.z), Frame.WORLD.offAxis(a.position))
        return Coedge(Edge(circle, angle, angle + PI, a, b), true)
    }

    private val a = Side(Vec3.X)
    private val b = Side(-Vec3.X)
    val left = a.rise.edge
    val right = b.rise.edge
    private val foot = arc(a.foot, b.foot)
    private val neck = arc(a.neck, b.neck)
    private val lip = arc(a.lip, b.lip)
    private val root = arc(b.root, a.root)
    private val peak = arc(b.peak, a.peak)
    private val toe = arc(b.toe, a.toe)
    private val first = Loop(listOf(foot, b.rise, neck.reversed(), a.rise.reversed()))
    private val second = Loop(listOf(neck, b.up, lip.reversed(), a.up.reversed()))
    private val flat = Loop(listOf(lip, b.over, root, a.over.reversed()))
    private val last = Loop(listOf(root.reversed(), b.out, peak, a.out.reversed()))
    private val mantle = Loop(listOf(toe, a.down.reversed(), peak.reversed(), b.down))
    private val floor = Loop(listOf(foot.reversed(), a.back.reversed(), toe.reversed(), b.back))
    private val wall = Face(Cone(level(0.0), radius, -slope), true, listOf(first), FaceName("wall"))
    private val drum = Face(Cylinder(level(0.0), radius), true, listOf(second), FaceName("drum"))
    val lid = Face(Plane(level(high)), true, listOf(flat), FaceName("lid"))
    private val slopeAbove = Face(Cone(level(high), inner, taper), false, listOf(last), FaceName("slope"))
    private val outerWall = Face(Cylinder(level(0.0), outer), true, listOf(mantle), FaceName("outside"))
    private val bottom = Face(Plane(level(low)), false, listOf(floor), FaceName("bottom"))
    val body = Body(listOf(a.face(false, "left"), b.face(true, "right"), wall, drum, lid, slopeAbove, outerWall, bottom))
}
