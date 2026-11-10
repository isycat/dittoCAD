package dittocad.exchange.step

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
}
