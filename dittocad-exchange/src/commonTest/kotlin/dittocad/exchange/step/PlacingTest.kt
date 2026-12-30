package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Faces other systems bound in ways the kernel does not, as it holds them: seams taken out, poles kept off. */
class PlacingTest {
    private fun ring(frame: Frame, radius: Double): Edge = Circle(frame, radius).let { circle ->
        val at = Vertex(circle.point(0.0))
        Edge(circle, 0.0, TWO_PI, at, at)
    }

    /** A cylinder's side bounded as another system writes it: one loop, round the bottom, up the seam, round the top, down. */
    @Test
    fun aSeamIsTakenOutLeavingTheTwoRings() {
        val bottom = ring(Frame.WORLD, 5.0)
        val top = ring(Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y), 5.0)
        val seam = Edge(Line(Vec3(5.0, 0.0, 0.0), Vec3.Z), 0.0, 10.0, bottom.startVertex, top.startVertex)
        val loop = Loop(listOf(Coedge(bottom, true), Coedge(seam, true), Coedge(top, false), Coedge(seam, false)))
        val rings = withoutSeams(listOf(loop))
        assertEquals(setOf(listOf(bottom), listOf(top)), rings.map { it.coedges.map(Coedge::edge) }.toSet())
        val face = Face(Cylinder(Frame.WORLD, 5.0), true, rings, FaceName("side"))
        assertTrue(Tessellator(0.02).mesh(Body(listOf(face))) is dittocad.kernel.diagnostics.Outcome.Done, "the side meshes as two rings")
    }

    @Test
    fun aLoopWithoutASeamIsLeftAsItIs() {
        val loop = Loop(listOf(Coedge(ring(Frame.WORLD, 5.0), true)))
        assertEquals(listOf(loop), withoutSeams(listOf(loop)))
    }

    /** A dome of 30° round the sphere's own pole, as another system may frame it: the pole is moved off it. */
    @Test
    fun aCapOverItsPoleIsFramedWithThePoleOff() {
        val (radius, angle) = 10.0 to PI / 6
        val sphere = Sphere(Frame.WORLD, radius)
        val rim = ring(Frame(Vec3(0.0, 0.0, radius * cos(angle)), Vec3.X, Vec3.Y), radius * sin(angle))
        // Seen from outside, from above, the dome lies to the left of its rim run counterclockwise.
        val loops = listOf(Loop(listOf(Coedge(rim, true))))
        // Framed as written it meshes too, one ring round the pole it holds: the halves of a ball bound by its seam alone are such.
        assertTrue(
            Tessellator(0.02).mesh(Body(listOf(Face(sphere, true, loops, FaceName("dome"))))) is dittocad.kernel.diagnostics.Outcome.Done,
        )
        val framed = poled(sphere, loops, forward = true)
        assertTrue(kotlin.math.abs(framed.frame.z dot Vec3.Z) < 1e-12, "the poles square to the dome's middle: ${framed.frame.z}")
        assertTrue(
            Tessellator(0.02).mesh(Body(listOf(Face(framed, true, loops, FaceName("dome"))))) is dittocad.kernel.diagnostics.Outcome.Done,
        )
    }

    /** The rest of the sphere beyond the same rim holds a pole whatever the frame: its frame is left as it was. */
    @Test
    fun moreThanAHemisphereKeepsItsFrame() {
        val (radius, angle) = 10.0 to PI / 6
        val sphere = Sphere(Frame.WORLD, radius)
        val rim = ring(Frame(Vec3(0.0, 0.0, radius * cos(angle)), Vec3.X, Vec3.Y), radius * sin(angle))
        assertEquals(sphere, poled(sphere, listOf(Loop(listOf(Coedge(rim, false)))), forward = true))
    }

    /**
     * Half a ball less a cap, as some files bound a turned ball's halves: a half circle round the cap's hole and two
     * arcs of a great circle meeting at the far side, the sphere framed with its poles in the face (338). The face
     * measures its true area so, its loop running once round the sphere about the pole it holds; and with the poles
     * moved off it, through the hole, it does too, and meshes.
     */
    @Test
    fun halfABallLessACapIsFramedThroughTheHole() {
        val radius = 16.0
        val across = 14.38749456993816
        val rimRadius = kotlin.math.sqrt(radius * radius - across * across)
        val (a, b, c) = listOf(Vec3(across, rimRadius, 0.0), Vec3(across, -rimRadius, 0.0), Vec3(-radius, 0.0, 0.0)).map(::Vertex)
        val rim = Edge(Circle(Frame(Vec3(across, 0.0, 0.0), Vec3.Z, Vec3.Y), rimRadius), PI / 2, 3 * PI / 2, a, b)
        val gap = kotlin.math.asin(rimRadius / radius)
        val below = Edge(Circle(Frame(Vec3.ZERO, Vec3.Y, Vec3.X), radius), PI / 2 + gap, 3 * PI / 2, b, c)
        val above = Edge(Circle(Frame.WORLD, radius), gap, PI, a, c)
        val loops = listOf(Loop(listOf(Coedge(rim, true), Coedge(below, true), Coedge(above, false))))
        val asWritten = Sphere(Frame(Vec3.ZERO, Vec3.Y, Vec3.X), radius)
        val face = { sphere: Sphere -> Body(listOf(Face(sphere, true, loops, FaceName("half")))) }
        val area = 2 * PI * radius * radius - PI * radius * (radius - across)
        assertEquals(area, MassProperties.of(face(asWritten)).area, 1e-6, "the half ball's area, a pole in the face")
        val framed = poled(asWritten, loops, forward = true)
        assertEquals(area, MassProperties.of(face(framed)).area, 1e-6, "the half ball's area")
        assertTrue(Tessellator(0.02).mesh(face(framed)) is dittocad.kernel.diagnostics.Outcome.Done, "it meshes")
    }

    /**
     * A band round a sphere between two circles even about its centre, framed with its poles on the band, as balls of a
     * public RC buggy file are: one pole is moved into a hole, and the band measures its whole area, not its negative.
     */
    @Test
    fun aBandEvenAboutTheCentreIsFramedWithThePolesOff() {
        val (radius, offset) = 3.4 to 2.0
        val sphere = Sphere(Frame.WORLD, radius)
        val across = sqrt(radius * radius - offset * offset)
        val (east, west) = listOf(offset, -offset).map { x -> ring(Frame(Vec3(x, 0.0, 0.0), Vec3.Y, Vec3.Z), across) }
        // Each circle runs counterclockwise about +x; seen from outside, the band lies left of the west one and right of the east.
        val loops = listOf(Loop(listOf(Coedge(east, false))), Loop(listOf(Coedge(west, true))))
        val face = Face(poled(sphere, loops, true), true, loops, FaceName("band"))
        val area = 2 * PI * radius * 2 * offset
        val measured = MassProperties.of(Body(listOf(face))).area
        assertTrue(kotlin.math.abs(measured - area) <= area * 1e-9, "the band measures $measured, $area")
        assertTrue(Tessellator(0.02).mesh(Body(listOf(face))) is dittocad.kernel.diagnostics.Outcome.Done, "the band meshes")
    }

    /**
     * A band round a sphere's equator split by a slot along its axis, one loop bounding it, framed with its poles off it:
     * the frame is kept. Turned, the band laps over itself across the parameters, and other systems find its loop crossing.
     */
    @Test
    fun aBandSplitByASlotKeepsTheFrameItsPolesAreOffIn() {
        val (radius, level, slot) = Triple(3.5, 0.47, 0.6)
        val sphere = Sphere(Frame.WORLD, radius)
        val corner = { u: Double, v: Double -> Vertex(sphere.point(Vec2(u, v))) }
        val (a, b) = corner(slot, -level) to corner(TWO_PI - slot, -level)
        val (c, d) = corner(TWO_PI - slot, level) to corner(slot, level)
        val rim = { v: Double -> Circle(Frame(Vec3(0.0, 0.0, radius * sin(v)), Vec3.X, Vec3.Y), radius * cos(v)) }
        val side = { u: Double -> Circle(Frame(Vec3.ZERO, Vec3(cos(u), sin(u), 0.0), Vec3.Z), radius) }
        val loop = Loop(
            listOf(
                Coedge(Edge(rim(-level), slot, TWO_PI - slot, a, b), true),
                Coedge(Edge(side(TWO_PI - slot), -level, level, b, c), true),
                Coedge(Edge(rim(level), slot, TWO_PI - slot, d, c), false),
                Coedge(Edge(side(slot), -level, level, a, d), false),
            ),
        )
        assertEquals(sphere, poled(sphere, listOf(loop), forward = true))
    }

    /**
     * A ball with a square window either side, each bounded by four arcs of great circles, framed with its poles on the
     * ball between them, as balls of a public RC buggy file are bounded by splines and ellipses: no window is round, so
     * the poles go one into each window, and the ball measures and meshes its whole area less the windows, not their
     * negative.
     */
    @Test
    fun aBallWithAWindowEitherSideIsFramedWithAPoleInEach() {
        val (radius, half) = 2.0 to 0.4
        val sphere = Sphere(Frame.WORLD, radius)
        // Each window's corners counterclockwise about its own middle, seen from outside: run backwards, the ball lies left.
        val windows = listOf(1.0, -1.0).map { side ->
            val corners = listOf(half to half, -half to half, -half to -half, half to -half)
                .map { (y, z) -> Vertex(Vec3(side, y * side, z).normalized() * radius) }
            val arcs = corners.indices.map { k ->
                val (from, to) = corners[k] to corners[(k + 1) % corners.size]
                val x = from.position.normalized()
                val y = (to.position - x * (to.position dot x)).normalized()
                Edge(Circle(Frame(Vec3.ZERO, x, y), radius), 0.0, acos(x dot to.position.normalized()), from, to)
            }
            Loop(arcs.map { Coedge(it, true) }).reversed()
        }
        val face = Face(poled(sphere, windows, true), true, windows, FaceName("ball"))
        // A spherical square's area is its corners' angles past a full turn, times the radius squared.
        val corner = listOf(Vec3(1.0, half, half), Vec3(1.0, -half, half), Vec3(1.0, half, -half)).map(Vec3::normalized).let { (v, a, b) ->
            val (toA, toB) = listOf(a, b).map { (it - v * (it dot v)).normalized() }
            acos(toA dot toB)
        }
        val area = 4 * PI * radius * radius - 2 * (4 * corner - 2 * PI) * radius * radius
        val measured = MassProperties.of(Body(listOf(face))).area
        assertTrue(kotlin.math.abs(measured - area) <= area * 1e-9, "the ball measures $measured, $area")
        val chord = 0.01
        val mesh = (Tessellator(chord).mesh(Body(listOf(face))) as dittocad.kernel.diagnostics.Outcome.Done).value.faces.single()
        val meshed = (mesh.triangles.indices step 3).sumOf { i ->
            val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
            ((b - a) cross (c - a)).length / 2.0
        }
        assertTrue(meshed <= area && meshed >= area * (1 - 0.01), "the ball meshes $meshed of $area")
    }
}
