package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.WiderEnds
import dittocad.kernel.geometry.BSplineSurface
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
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class ConicalValleyTest {
    private val valley = ConicalSlot()
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val rim = valley.lip.edge

    @Test
    fun aBevelCutsBelowTheValleyFloor() {
        val body = valley.body
        val before = checkedProperties(body).volume
        val result = Blends.chamfer(body, listOf(rim), distance, "bevel").orThrow()
        val a = distance / hypot(1.0, valley.up)
        val b = distance / hypot(1.0, valley.down)
        val area = a * b * (valley.up + valley.down) / 2.0
        val centroid = valley.radius - (a * valley.up + b * valley.down) / 3.0
        assertEquals(valley.turn * centroid * area, before - checkedProperties(result).volume, tolerance.linear * before)
        assertSame(body.answers, result.descent?.from)
        assertSame(valley.bottom, result.faceCalled(valley.bottom.name))
        assertEquals(body.faces.size + 1, result.faces.size)
    }

    @Test
    fun contactsBeyondTheRimNeedAnotherSupport() {
        val ends = WiderEnds(valley.body, tolerance)
        assertNull(ends.valleySupports(rim, valley.radius))
        assertNull(ends.valleySupports(valley.lid.edges.first(), distance))
    }

    @Test
    fun extendingThePatchesOnlyAsksAtTheEnds() {
        fun visits(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(10.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(valley.body.faces + others.flatMap { it.faces })
            val far = others.last().faces.last()
            var visits = 0
            val ends = WiderEnds(group, tolerance) { vertex ->
                group.edgesEnding(vertex).also { visits += it.size }
            }
            val wider = assertNotNull(ends.valleySupports(rim, distance))
            assertSame(far, wider.faceCalled(far.name))
            return visits
        }
        assertEquals(6, visits(10))
        assertEquals(6, visits(1000))
    }
}

private class ConicalSlot {
    val radius = 5.0
    val turn = PI / 3
    val up = 0.5
    val down = 1.5
    private val height = 2.0
    private val outer = radius + height * up
    private val inner = radius - height * down
    private val base = radius - height * up
    private val frame = Frame.WORLD

    private fun level(h: Double) = frame.copy(origin = Vec3.Z * h)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val span = b.position - a.position
        return Coedge(Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b), true)
    }

    private fun arc(r: Double, z: Double, range: ClosedFloatingPointRange<Double>, a: Vertex, b: Vertex) =
        Coedge(Edge(Circle(level(z), r), range.start, range.endInclusive, a, b), true)

    private inner class Side(angle: Double) {
        private val radial = Vec3(cos(angle), sin(angle), 0.0)
        val foot = Vertex(radial * radius)
        val inTop = Vertex(radial * inner + Vec3.Z * height)
        val outTop = Vertex(radial * outer + Vec3.Z * height)
        val inside = line(foot, inTop)
        val outside = line(foot, outTop)
        val across = line(inTop, outTop)

        fun wall(forward: Boolean, label: String): Face {
            val span = listOf(inner, outer)
            val levels = listOf(0.0, height)
            val net = span.map { r -> levels.map { z -> radial * r + Vec3.Z * z } }
            val surface = BSplineSurface(1, 1, span.flatMap { listOf(it, it) }, levels.flatMap { listOf(it, it) }, net)
            val loop = Loop(listOf(outside.reversed(), inside, across))
            return Face(surface, forward, listOf(if (forward) loop.reversed() else loop), FaceName(label))
        }
    }

    private val left = Side(0.0)
    private val right = Side(turn)
    val lip = arc(radius, 0.0, 0.0..turn, left.foot, right.foot)
    private val rim = arc(inner, height, 0.0..turn, left.inTop, right.inTop)
    private val rest = arc(outer, height, turn..2 * PI, right.outTop, left.outTop)
    private val toe = Vertex(Vec3.X * base - Vec3.Z * height)
    private val low = arc(base, -height, 0.0..2 * PI, toe, toe)
    private val exterior = Loop(listOf(lip.reversed(), left.outside, rest.reversed(), right.outside.reversed()))
    private val recess = Loop(listOf(lip, right.inside, rim.reversed(), left.inside.reversed()))
    private val roof = Loop(listOf(rim, right.across, rest, left.across.reversed()))
    val lid = Face(Plane(level(height)), true, listOf(roof), FaceName("lid"))
    val bottom = Face(Plane(level(-height)), false, listOf(Loop(listOf(low.reversed()))), FaceName("bottom"))
    val body = Body(
        listOf(
            Face(Cone(frame, radius, up), true, listOf(exterior, Loop(listOf(low))), FaceName("wall")),
            Face(Cone(frame, radius, -down), true, listOf(recess), FaceName("recess")),
            left.wall(false, "left"),
            right.wall(true, "right"),
            lid,
            bottom,
        ),
    )
}
