package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RIM = 5.05
private const val DEPTH = 3.03

/**
 * Half of a drill point, as a file writes the bottom of a blind hole: a cone from its apex up to the hole's rim,
 * parted in two along a plane through its axis, so each half is bounded by two lines from the apex and half the rim.
 * The apex has no angle round the axis of its own: taken at angle 0 it stretched the half's span of angles to the
 * whole turn, and the first line scanned across it was its own edge. Its "inner" points lay on its boundary, and a ray
 * from one along a seam of the hole found a NIST part's intersection with itself inside out (report 405).
 */
class HalfConeInteriorTest {
    private fun half(frameX: Vec3, from: Double, forward: Boolean): Face {
        val frame = Frame.fromZ(Vec3(230.0, 135.0, -30.0), Vec3.Z, frameX)
        val cone = Cone(frame, RIM, RIM / DEPTH)
        val apex = Vertex(frame.origin - frame.z * DEPTH)
        val rim = Circle(frame, RIM)
        val (a, b) = Vertex(rim.point(from)) to Vertex(rim.point(from + PI))
        val line = { p: Vertex, q: Vertex ->
            (q.position - p.position).let { Edge(Line(p.position, it.normalized()), 0.0, it.length, p, q) }
        }
        val arc = Edge(rim, from, from + PI, a, b)
        // Seen from outside the cone, round the half counterclockwise: up one line, back along the rim, down the other.
        val loop = Loop(listOf(Coedge(line(apex, b), true), Coedge(arc, false), Coedge(line(a, apex), true)))
        return Face(cone, forward, listOf(if (forward) loop else loop.reversed()), FaceName("half"))
    }

    @Test
    fun theInnerPointsOfHalfADrillPointLieInsideIt() {
        for (x in listOf(Vec3.X, -Vec3.X, Vec3.Y)) {
            for (from in listOf(0.0, PI / 2, PI, 1.0)) {
                for (forward in listOf(true, false)) {
                    val face = half(x, from, forward)
                    val found = face.interiorPoints().take(4).map { face.locate(it, Tolerance.DEFAULT) }
                    assertEquals(List(found.size) { Containment.INSIDE }, found, "frame x $x, from $from, forward $forward")
                }
            }
        }
    }

    /** The half as the NIST part writes it: its cone's frame turned half a turn about its axis, its rim's a quarter less. */
    @Test
    fun theInnerPointsOfTheNistPartsHalfLieInsideIt() {
        val apex = Vertex(Vec3(230.0, 135.0, -33.03434612609))
        val (a, b) = Vertex(Vec3(224.95, 135.0, -30.0)) to Vertex(Vec3(235.05, 135.0, -30.0))
        val cone = Cone(Frame(Vec3(230.0, 135.0, -31.14868755092), -Vec3.X, -Vec3.Y), 3.138262877374, 1.6642794823497848)
        val rim = Circle(Frame(Vec3(230.0, 135.0, -30.0), -Vec3.X, Vec3.Y), RIM)
        val line = { p: Vertex, q: Vertex ->
            (q.position - p.position).let { Edge(Line(p.position, it.normalized()), 0.0, it.length, p, q) }
        }
        val loop = Loop(listOf(Coedge(line(apex, b), true), Coedge(Edge(rim, 0.0, PI, a, b), false), Coedge(line(apex, a), false)))
        val face = Face(cone, false, listOf(loop), FaceName("solid 20700.face19"))
        val found = face.interiorPoints().take(4).map { it to face.locate(it, Tolerance.DEFAULT) }
        assertEquals(List(found.size) { Containment.INSIDE }, found.map { it.second }, "$found")
    }
}
