package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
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
import kotlin.math.cos
import kotlin.math.sin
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
        assertTrue(
            Tessellator(0.02).mesh(Body(listOf(Face(sphere, true, loops, FaceName("dome"))))) !is dittocad.kernel.diagnostics.Outcome.Done,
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
     * Half a ball less a cap, as some files bound a turned ball's halves: a half circle round the cap's hole and two arcs
     * of a great circle meeting at the far side, the sphere framed with its poles in the face (338). The poles are moved
     * off it, through the hole, and the face holds its true area and meshes.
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
        assertTrue(kotlin.math.abs(MassProperties.of(face(asWritten)).area - area) > 1.0, "the file's frame puts a pole in the face")
        val framed = poled(asWritten, loops, forward = true)
        assertEquals(area, MassProperties.of(face(framed)).area, 1e-6, "the half ball's area")
        assertTrue(Tessellator(0.02).mesh(face(framed)) is dittocad.kernel.diagnostics.Outcome.Done, "it meshes")
    }
}
