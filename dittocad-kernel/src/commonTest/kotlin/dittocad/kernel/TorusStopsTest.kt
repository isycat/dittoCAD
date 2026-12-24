package dittocad.kernel

import dittocad.kernel.construct.TorusStops
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.hermiteThrough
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
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TorusStopsTest {
    private val fit = Tolerance(linear = 0.001)
    private val thickness = 0.5
    private val major = 8.0
    private val minor = 0.7
    private val slope = 0.025
    private val end = PI / 12.0
    private val frame = Frame(Vec3.Z * minor, Vec3.X, Vec3(0.0, 1.0, -slope).normalized())

    // The inclined plane gives y at each torus latitude.
    private fun seam(a: Double, offset: Double = 0.0): Vec3 {
        val z = minor * cos(a)
        val y = offset + (minor - z) / slope
        val radius = major + minor * sin(a)
        return Vec3(sqrt(radius * radius - y * y), y, z)
    }

    private fun direction(a: Double, offset: Double): Vec3 {
        val p = seam(a, offset)
        val dy = minor * sin(a) / slope
        val dx = ((major + minor * sin(a)) * p.z - p.y * dy) / p.x
        return Vec3(dx, dy, -minor * sin(a))
    }

    private fun line(a: Vertex, b: Vertex): Coedge {
        val along = b.position - a.position
        return Coedge(Edge(Line(a.position, along.normalized()), 0.0, along.length, a, b), true)
    }

    private fun corner(offset: Double = 0.0, depth: Double = PI / 2.0): List<Face> {
        val curve = hermiteThrough({ seam(it, offset) }, { direction(it, offset) }, 0.0, end, Tolerance.DEFAULT.linear)
        val a = Vertex(seam(0.0, offset))
        val b = Vertex(seam(end, offset))
        val c = Vertex(b.position.copy(x = major + minor))
        val d = Vertex(Vec3(major + minor, offset, minor))
        val cross = Coedge(Edge(curve, curve.from, curve.to, a, b), true)
        val joint = line(d, a)
        val tilt = Loop(listOf(cross, line(b, c), line(c, d), joint)).reversed()
        val to = PI / 2.0
        val e = Vertex(Vec3(0.0, major, minor))
        val rim = Circle(Frame(frame.origin, Vec3.X, Vec3.Y), major)
        val contact = Coedge(Edge(rim, atan2(offset, a.position.x), to, a, e), true)
        val h = Vertex(Vec3(0.0, offset - minor, minor))
        val i = Vertex(Vec3(major + minor, offset - minor, minor))
        val cap = Loop(listOf(contact, line(e, h), line(h, i), line(i, d), joint))
        val axis = b.position.copy(z = 0.0).normalized()
        val radius = major + minor * sin(depth)
        val middle = Vec3.Z * (minor * cos(depth))
        val g = Vertex(middle + axis * radius)
        val side = Circle(Frame(axis * major, axis, Vec3.Z), minor)
        val down = Coedge(Edge(side, to - depth, to - end, g, b), false)
        val f = Vertex(middle + Vec3.Y * radius)
        val lower = Circle(Frame(middle, Vec3.X, Vec3.Y), radius)
        val bottom = Coedge(Edge(lower, atan2(axis.y, axis.x), to, g, f), true)
        val last = Circle(Frame(Vec3.Y * major, Vec3.Y, Vec3.Z), minor)
        val upright = Coedge(Edge(last, to - depth, to, f, e), true)
        val torus = Loop(listOf(contact.reversed(), cross, down, bottom, upright))
        return listOf(
            Face(Torus(Frame.WORLD, major, minor), true, listOf(torus), FaceName("round")),
            Face(Plane(frame.copy(origin = d.position)), true, listOf(tilt), FaceName("incline")),
            Face(Plane(rim.frame), true, listOf(cap), FaceName("cap")),
        )
    }

    @Test
    fun theEndPlaneMeetsTheCapAtTheTangentCircle() {
        val offset = 7.0
        val faces = corner(offset)
        val (round, tilt, cap) = faces
        val start = atan2(offset, seam(0.0, offset).x)
        val y = offset + thickness * (1.0 - frame.z.z) / slope - thickness * frame.z.y
        val target = Vec3(sqrt(major * major - y * y), y, minor - thickness)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val stock = Body(faces + far)
            var seen = 0
            val stops = TorusStops(emptySet(), setOf(cap), thickness, fit) { stock.facesOn(it).also { seen++ } }
            val wall = assertNotNull(stops.tool(tilt, "wall"))
            val at = wall.vertices.minBy { it.position.distanceTo(target) }.position
            assertNear(target, at)
            assertNear(atan2(at.y, at.x), start + stops.turn(round, start))
            assertNear(major, sqrt(at.x * at.x + at.y * at.y))
            val radial = target.copy(z = 0.0).normalized()
            val depth = (minor - thickness) * (radial dot frame.z) / frame.z.z
            val shoulder = target + radial * (minor - thickness) - Vec3.Z * depth
            val tip = wall.vertices.minBy { it.position.distanceTo(shoulder) }.position
            assertNear(shoulder, tip)
            assertTrue(target.z - tip.z > fit.linear)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aShallowRoundKeepsTheOriginalSplineOutsideItsSweep() {
        val offset = 7.0
        val faces = corner(offset, PI / 6.0)
        val (round, tilt, cap) = faces
        val stops = TorusStops(emptySet(), setOf(cap), thickness, fit, Body(faces)::facesOn)
        val wall = assertNotNull(stops.tool(tilt, "wall"))
        val angle = acos(1.0 - thickness * (1.0 - frame.z.z) / minor)
        val expected = seam(angle, offset) - frame.z * thickness
        val edge = wall.vertices.minBy { it.position.distanceTo(expected) }.position
        val start = atan2(offset, seam(0.0, offset).x)
        assertNear(expected, edge, fit.linear)
        assertNear(atan2(edge.y, edge.x), start + stops.turn(round, start))
    }

    @Test
    fun theEndOfTheRoundFollowsTheClippedIncline() {
        val faces = corner()
        val (round, tilt, cap) = faces
        val body = Body(faces)
        val uncut = TorusStops(emptySet(), emptySet(), thickness, fit, body::facesOn)
        assertNull(uncut.tool(tilt, "wall"))
        assertEquals(0.0, uncut.turn(round, 0.0))
        val opened = TorusStops(setOf(tilt.name), setOf(cap), thickness, fit, body::facesOn)
        assertEquals(0.0, opened.turn(round, 0.0))
        val angle = acos(1.0 - thickness * (1.0 - frame.z.z) / minor)
        val expected = seam(angle) - frame.z * thickness
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val stock = Body(faces + far)
            var seen = 0
            val stops = TorusStops(emptySet(), setOf(cap), thickness, fit) { stock.facesOn(it).also { seen++ } }
            val wall = assertNotNull(stops.tool(tilt, "wall"))
            val edge = wall.vertices.minBy { it.position.distanceTo(expected) }.position
            assertNear(expected, edge, fit.linear)
            val turn = stops.turn(round, 0.0)
            assertTrue(abs(turn) > fit.angular)
            assertNear(atan2(edge.y, edge.x), turn)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
