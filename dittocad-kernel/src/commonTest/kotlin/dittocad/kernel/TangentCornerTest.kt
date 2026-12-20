package dittocad.kernel

import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.TangentShoulder
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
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
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TangentCornerTest {
    private val radius = 4.0
    private val length = 24.0
    private val thickness = 2.0
    private val sides = 6
    private val half = PI / sides
    private val contact = Frame.WORLD.copy(origin = Vec3.Z * length)
    private val top = Frame.WORLD.copy(origin = Vec3.Z * (length + thickness))
    private fun radial(a: Double) = Vec3(cos(a), sin(a), 0.0)

    private fun span(a: Vertex, b: Vertex): Coedge {
        val step = b.position - a.position
        return Coedge(Edge(Line(a.position, step.normalized()), 0.0, step.length, a, b), true)
    }

    private inner class Corner(val i: Int) {
        val angle = 2 * half * i
        val point = radial(angle) * (radius / cos(half))
        val foot = Vertex(point + contact.origin)
        val head = Vertex(point + top.origin)
        val tangent = Vertex(radial(angle + half) * radius + contact.origin)
        val rail = span(foot, head)
        val side = span(foot, tangent)
    }

    private inner class Segment(val from: Corner, val to: Corner) {
        val hi = span(from.head, to.head)
        val rise = span(from.tangent, to.foot)
        val arc = Coedge(
            Edge(Circle(contact, radius), from.angle + half, from.angle + 3 * half, from.tangent, to.tangent),
            true,
        )
        val lobe = Face(
            Plane(contact),
            false,
            listOf(Loop(listOf(arc, to.side.reversed(), rise.reversed()))),
            FaceName("lobe${to.i}"),
        )
        val face = Face(
            Plane(Frame.fromZ(from.tangent.position, radial(from.angle + half))),
            true,
            listOf(Loop(listOf(from.side, rise, to.rail, hi.reversed(), from.rail.reversed()))),
            FaceName("side${from.i}"),
        )
    }

    private fun bolt(): Body {
        val corners = List(sides) { Corner(it) }
        val flats = (corners + corners.first()).zipWithNext { a, b -> Segment(a, b) }
        val vertex = Vertex(Vec3.X * radius)
        val edge = Edge(Circle(Frame.WORLD, radius), 0.0, 2 * PI, vertex, vertex)
        val floor = Loop(listOf(Coedge(edge, true)))
        val rod = Face(
            Cylinder(Frame.WORLD, radius),
            true,
            listOf(floor, Loop(flats.map { it.arc }).reversed()),
            FaceName("shaft"),
        )
        val head = Face(Plane(top), true, listOf(Loop(flats.map { it.hi })), FaceName("head"))
        val cap = Face(Plane(Frame.WORLD), false, listOf(floor.reversed()), FaceName("base"))
        return Body(listOf(rod, cap, head) + flats.flatMap { listOf(it.lobe, it.face) })
    }

    @Test
    fun onlyFourEdgesFindTheShaftAndTheFlats() {
        val head = bolt()
        val face = assertNotNull(head.faceCalled(FaceName("lobe1")))
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * radius, 2.0 * it, 0.0), "box$it") }
            val group = Body(head.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visited = 0
            val change = TangentShoulder(group, Tolerance.DEFAULT) { edge ->
                visited++
                assertTrue(edge in head.edges)
                group.facesOn(edge)
            }
            val out = assertNotNull(change.shifted(face, Vec3.Z * (thickness / 4)))
            assertSame(distant, out.faceCalled(distant.name))
            return visited
        }
        assertEquals(4, reads(10))
        assertEquals(4, reads(1000))
    }

    @Test
    fun aLobeLeavesItsNeighboursAlongTheLineOfTangency() {
        val source = bolt()
        val before = checkedProperties(source).volume
        val area = radius * radius * (tan(half) - half)
        val by = thickness / 4
        val moved = Shells.shiftFace(source, FaceName("lobe1"), Vec3.Z * by).orThrow()
        assertNear(before - by * area, checkedProperties(moved).volume)
        assertEquals(source.edges.size + 2, moved.edges.size)
        val shaft = assertNotNull(moved.faceCalled(FaceName("shaft")))
        val joins = shaft.edges.filter { it.curve is Line }
        assertEquals(2, joins.size)
        joins.forEach { assertNear(by, it.startVertex.position.distanceTo(it.endVertex.position)) }
    }
}
