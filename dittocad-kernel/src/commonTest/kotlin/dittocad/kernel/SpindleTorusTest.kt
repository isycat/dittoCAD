package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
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
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MAJOR = 1.27
private const val MINOR = 1.8
private const val CHORD = 0.002

/**
 * A torus whose tube is wider than its axis is far, which passes through itself at two points on its axis: a file's
 * small fillet where a hole meets a cone brings a face with a corner there (the Wabeco base plate). Every u is one
 * point there, so the face fans out from it across its whole sweep round the axis.
 */
class SpindleTorusTest {
    private val axis = Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))

    /** The angle round the tube, from outward, at which the tube meets the axis below the middle. */
    private val apexAngle = PI + acos(MAJOR / MINOR)

    private fun meshArea(mesh: FaceMesh): Double = (mesh.triangles.indices step 3).sumOf { i ->
        val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
        ((b - a) cross (c - a)).length / 2.0
    }

    @Test
    fun aFaceWithACornerWhereTheTubeMeetsTheAxisFansOutFromIt() {
        val torus = Torus(axis, MAJOR, MINOR)
        val sweep = PI / 2
        val low = 3 * PI / 2
        val apex = Vertex(Vec3(0.0, 0.0, -sqrt(MINOR * MINOR - MAJOR * MAJOR)))
        val tube = { u: Double ->
            val out = axis.x * cos(u) + axis.y * sin(u)
            Circle(Frame(out * MAJOR, out, axis.z), MINOR)
        }
        val (first, second) = listOf(0.0, sweep).map { u -> Vertex(tube(u).point(low)) }
        val down = Edge(tube(0.0), apexAngle, low, apex, first)
        val round = Edge(Circle(Frame(Vec3(0.0, 0.0, -MINOR), axis.x, axis.y), MAJOR), 0.0, sweep, first, second)
        val up = Edge(tube(sweep), apexAngle, low, apex, second)
        val face = Face(torus, true, listOf(Loop(listOf(Coedge(up, true), Coedge(round, false), Coedge(down, false)))), FaceName("spindle"))
        val exact = sweep * MINOR * (MAJOR * (low - apexAngle) + MINOR * (sin(low) - sin(apexAngle)))
        val measured = face.area()
        assertTrue(abs(measured - exact) <= exact * 1e-9, "the face measures $measured, $exact")
        val meshed = meshArea(Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single())
        assertTrue(meshed <= exact && meshed >= exact * 0.99, "mesh area $meshed, the face $exact")
        val holds = { u: Double, v: Double -> face.locate(torus.point(Vec2(u, v)), Tolerance.DEFAULT) }
        assertEquals(Containment.INSIDE, holds(sweep / 2, (low + apexAngle) / 2))
        assertEquals(Containment.OUTSIDE, holds(sweep / 2, 0.0))
        assertEquals(Containment.OUTSIDE, holds(sweep / 2, -(low + apexAngle) / 2))
        assertEquals(Containment.OUTSIDE, holds(-sweep / 2, (low + apexAngle) / 2))
        assertTrue(face.interiorPoints().isNotEmpty())
    }
}
