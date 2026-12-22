package dittocad.kernel

import dittocad.kernel.construct.SeamedRound
import dittocad.kernel.construct.ShiftMove
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.geometry.written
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class SeamedRoundTest {
    private val fit = Tolerance.DEFAULT
    private val axis = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
    private val major = 4.0
    private val radius = 0.5
    private val centre = Vec3.X * major
    private val arc = Circle(Frame(centre, Vec3.X, Vec3.Z), radius)
    private val start = Vertex(arc.point(0.0))
    private val end = Vertex(arc.point(PI / 2))
    private val seam = Edge(arc, 0.0, PI / 2, start, end)

    private fun ring(v: Vertex, r: Double): Edge {
        val curve = conicArc(Vec3.Z * v.position.z, Vec3.X * r, Vec3.Y * r, 0.0, 2 * PI)
        return Edge(curve, 0.0, 2 * PI, v, v)
    }

    private val bottom = ring(start, major + radius)
    private val top = ring(end, major)
    private val wall = Face(Cylinder(axis, major + radius), true, listOf(Loop(listOf(Coedge(bottom, false)))), FaceName("wall"))
    private val lid = Face(Plane(axis.copy(origin = Vec3.Z * radius)), true, listOf(Loop(listOf(Coedge(top, true)))), FaceName("lid"))
    private val rails = listOf(bottom to wall, top to lid)
    private val torus = Torus(axis, major, radius)
    private val loop = Loop(listOf(Coedge(bottom, true), Coedge(seam, true), Coedge(top, false), Coedge(seam, false)))
    private val round = Face(torus.written(centre, true), true, listOf(loop), FaceName("round"))

    @Test
    fun aCircularSeamRecoversTheSupportAndKeepsBothEndsOnItsSection() {
        val closed = assertNotNull(SeamedRound.of(round, emptySet(), { rails }, fit))
        val recovered = assertIs<Torus>(closed.support.surface)
        assertNear(major, recovered.major)
        assertNear(radius, recovered.minor)
        assertSame(loop, closed.support.loops.single())
        val move = ShiftMove(emptySet(), Vec3.ZERO, fit, major + radius, anew = listOf(closed))
        val section = assertIs<Circle>(move.smooth(seam, round, round, start.position, end.position))
        assertNear(radius, section.radius)
        assertNear(0.0, centre.distanceTo(section.frame.origin))
        assertIs<Outcome.Failed>(outcomeOf { move.smooth(seam, round, round, start.position, centre) })
    }

    @Test
    fun aMissingSupportCannotDefineTheOriginalRound() {
        assertNull(SeamedRound.of(round, setOf(lid.name), { rails }, fit))
    }

    @Test
    fun onlyTheSupportingRailsAreRead() {
        for (size in listOf(10, 1000)) {
            val far = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (major * (it + 1)), "far$it").faces }
            val body = Body(listOf(round, wall, lid) + far)
            var reads = 0
            val beside = { face: Face ->
                face.edges.flatMap { edge ->
                    reads++
                    body.facesOn(edge).filterNot { it === face }.map { edge to it }
                }
            }
            val found = assertNotNull(SeamedRound.of(round, emptySet(), beside, fit))
            assertNear(radius, assertIs<Torus>(found.support.surface).minor)
            assertEquals(round.edges.size, reads)
        }
    }
}
