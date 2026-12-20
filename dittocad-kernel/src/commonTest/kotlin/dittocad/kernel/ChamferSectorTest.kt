package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.area
import dittocad.kernel.construct.ChamferSector
import dittocad.kernel.construct.SectorSupport
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChamferSectorTest {
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val part = CurvedSector()
    private val source = part.body
    private val name = part.cap.name

    private fun sharp(): Body = Shells.moveFace(source, name, distance, tolerance).orThrow()

    @Test
    fun aClosedArcExtendsTheSameWalls() {
        val closed = sharp()
        assertEquals(source.faces.size - 1, closed.faces.size)
        assertTrue(MassProperties.of(closed).volume > MassProperties.of(source).volume)
        assertNull(closed.faceCalled(name))
        assertEquals(emptyList(), BodyCheck.findings(closed, tolerance.over(closed)))
        val arc = part.rim(closed)
        assertEquals(part.outer, assertIs<Circle>(arc.curve).radius, tolerance.linear)
        assertEquals(part.height, arc.midpoint.z, tolerance.linear)
        assertNear(part.footprint * part.height, MassProperties.of(closed).volume)
        val contact = (part.outer - part.shoulder) / hypot(1.0, part.slope)
        val sector = ChamferSector(source, tolerance)
        assertNull(sector.closed(part.cap, contact - 2 * tolerance.linear))
        val atContact = assertNotNull(sector.closed(part.cap, contact))
        assertNear(part.footprint * part.height, MassProperties.of(atContact).volume)
    }

    @Test
    fun onlyEdgesAtTheSectorAreRead() {
        fun reads(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(2 * part.outer, 2.0 * it, 0.0), "box$it") }
            val group = Body(source.faces + others.flatMap { it.faces })
            val distant = others.last().faces.last()
            var visits = 0
            val edit = ChamferSector(group, tolerance) {
                visits++
                assertTrue(it in source.edges)
                group.facesOn(it)
            }
            val closed = assertNotNull(edit.closed(part.cap, distance))
            assertSame(distant, closed.faceCalled(distant.name))
            assertEquals(part.outer, assertIs<Circle>(part.rim(closed).curve).radius, tolerance.linear)
            assertTrue(visits > 0)
            return visits
        }
        assertEquals(reads(10), reads(1000))
    }

    @Test
    fun aRoundOnTheOuterEdgeKeepsItsRadiusAndContactCircle() {
        val closed = sharp()
        val sector = assertNotNull(SectorSupport.of(source, closed, part.cap, tolerance))
        val made = assertNotNull(sector.rounded(closed, part.tipName, distance, "round"))
        val round = made.faces.single { it.surface is Torus }
        val tube = round.surface as Torus
        val upright = assertIs<Cone>(made.faceCalled(name)?.surface)
        val onset = round.edges.single { name in made.facesOn(it).map(Face::name) }
        val contact = assertIs<Circle>(onset.curve)
        val projected = distance / hypot(1.0, part.slope)
        val radius = part.outer - distance + projected
        val depth = (radius - part.shoulder) / part.slope
        assertEquals(distance, tube.minor, tolerance.linear)
        assertEquals(part.outer - distance, tube.major, tolerance.linear)
        assertEquals(part.height - depth - projected * part.slope, tube.frame.origin.z, tolerance.linear)
        assertEquals(radius, contact.radius, tolerance.linear)
        assertEquals(part.height - depth, onset.midpoint.z, tolerance.linear)
        assertEquals(0.0, part.cone.signedDistance(onset.midpoint), tolerance.linear)
        assertEquals(-1.0 / part.slope, upright.slope, tolerance.angular)
        assertEquals(emptyList(), BodyCheck.findings(made, tolerance.over(made)))
    }

    @Test
    fun aRoundOnTheFlankKeepsTheOriginalSpine() {
        val closed = sharp()
        val support = assertNotNull(SectorSupport.of(source, closed, part.cap, tolerance))
        val moved = assertNotNull(support.rounded(closed, part.wall.name, distance, "round"))
        val pipe = moved.faces.single { it.surface is Pipe }.surface as Pipe
        val end = moved.faces.single { it.surface is Ruled }
        val old = end.edges.single { moved.facesOn(it).any { it.surface === pipe } }
        assertEquals(distance, pipe.radius, tolerance.linear)
        assertEquals(3, end.edges.size)
        assertEquals(0.0, part.cone.signedDistance(old.midpoint), tolerance.linear)
        assertEquals(0.0, pipe.signedDistance(old.midpoint), tolerance.linear)
        assertEquals(emptyList(), BodyCheck.findings(moved, tolerance.over(moved)))
    }
}

private class CurvedSector {
    val shoulder = 10.0
    val outer = 11.0
    val height = 5.0
    val slope = 6.0
    private val root = 8.75
    private val centre = 9.5
    private val radius = 6.0
    private val width = 0.08
    private val sweep = 0.3
    private val tipHeight = height - (outer - shoulder) / slope
    private val plane = Plane(Frame.WORLD.copy(origin = Vec3.Z * height))
    val cone = Cone(plane.frame, shoulder, -slope)

    private fun polar(angle: Double) = Vec3(cos(angle), sin(angle), 0.0)

    private fun line(a: Vertex, b: Vertex): Coedge {
        val delta = b.position - a.position
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private fun arc(a: Vertex, b: Vertex, circle: Circle): Coedge {
        val start = circle.parameter(a.position)
        val end = wrapped(circle.parameter(b.position), start, TWO_PI)
        return Coedge(Edge(circle, start, end, a, b), true)
    }

    private fun arc(a: Vertex, b: Vertex, r: Double) = arc(a, b, Circle(Frame.WORLD.copy(origin = Vec3.Z * a.position.z), r))

    private fun angle(r: Double) = acos((r * r + centre * centre - radius * radius) / (2 * centre * r))

    private inner class Post(p: Vec3, level: Double) {
        val below = Vertex(p)
        val above = Vertex(p + Vec3.Z * level)
        val up = line(below, above)
    }

    private val axis = Post(Vec3.ZERO, height)

    private inner class End(private val sign: Double, private val label: String) {
        private val offset = sign * (width - angle(shoulder))
        val frame = Frame.WORLD.copy(origin = polar(offset) * centre)
        val side = Cylinder(frame, radius)
        private fun at(r: Double) = polar(offset + sign * angle(r)) * r
        val sector = Post(polar(sign * sweep) * root, height)
        val notch = Post(at(root), height)
        val meeting = Vertex(at(shoulder) + Vec3.Z * height)
        val crest = Post(at(outer), tipHeight)
        private val path = SectionAcross(cone, side, sign * width, 0.0, tipHeight - height)
        val seam = Coedge(Edge(path, 0.0, 1.0, meeting, crest.above), true)
        val start = line(axis.above, sector.above)
        val bottom = line(axis.below, sector.below)
        val rootArc = if (sign < 0) arc(sector.above, notch.above, root) else arc(notch.above, sector.above, root).reversed()
        val rootBottom = if (sign < 0) arc(sector.below, notch.below, root) else arc(notch.below, sector.below, root).reversed()
        private val flatCircle = Circle(frame.copy(origin = frame.origin + Vec3.Z * height), radius)
        val rim = if (sign < 0) arc(notch.above, meeting, flatCircle) else arc(meeting, notch.above, flatCircle).reversed()
        private val under = Circle(frame, radius)
        val low = if (sign < 0) arc(notch.below, crest.below, under) else arc(crest.below, notch.below, under).reversed()

        private fun flank(id: String, surface: Surface, vararg edges: Coedge): Face {
            val loop = Loop(edges.toList())
            return Face(surface, true, listOf(if (sign < 0) loop else loop.reversed()), FaceName("$label$id"))
        }

        val wall = flank("wall", side, low, crest.up, seam.reversed(), rim.reversed(), notch.up.reversed())
        val base = flank("base", Cylinder(Frame.WORLD, root), rootBottom, notch.up, rootArc.reversed(), sector.up.reversed())
        private val normal = Plane(Frame(Vec3.ZERO, polar(sign * sweep) * -sign, Vec3.Z))
        val radialFace = flank("end", normal, bottom, sector.up, start.reversed(), axis.up.reversed())
    }

    private val a = End(-1.0, "a")
    private val b = End(1.0, "b")
    val wall = a.wall
    private val flat = arc(a.meeting, b.meeting, shoulder)
    private val arc = arc(a.crest.above, b.crest.above, outer)
    private val under = arc(a.crest.below, b.crest.below, outer)

    private fun face(label: String, surface: Surface, vararg edges: Coedge) =
        Face(surface, true, listOf(Loop(edges.toList())), FaceName(label))

    private val top = face("top", plane, a.start, a.rootArc, a.rim, flat, b.rim.reversed(), b.rootArc.reversed(), b.start.reversed())
    val cap = face("bevel", cone, a.seam, arc, b.seam.reversed(), flat.reversed())
    private val rim = face("tip", Cylinder(Frame.WORLD, outer), under, b.crest.up, arc.reversed(), a.crest.up.reversed())
    val tipName = rim.name
    private val floor = Loop(listOf(a.bottom, a.rootBottom, a.low, under, b.low.reversed(), b.rootBottom.reversed(), b.bottom.reversed()))
    private val base = Face(Plane(Frame.WORLD), false, listOf(floor.reversed()), FaceName("base"))
    val footprint = base.area()
    val body = Body(listOf(top, cap, rim, base, a.wall, b.wall, a.base, b.base, a.radialFace, b.radialFace))

    fun rim(closed: Body) = checkNotNull(closed.faceCalled(rim.name)).edges.single { edge ->
        closed.facesOn(edge).any { it.name == top.name }
    }
}
