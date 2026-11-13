package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val MAJOR = 50.0
private const val MINOR = 10.0
private const val CHORD = 0.02

/**
 * A bent pipe's wall: a torus face round its whole tube, bounded by the tube's circles at the bend's two ends, as files
 * of piping and robots bring them. It is meshed and measured, wherever its ends lie round the axis and its tube's seam.
 */
class BentPipeTest {
    private val axis = Frame(Vec3.ZERO, Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))

    /** The tube's circle at angle [u] round the axis, starting at the tube's angle [start], once round. */
    private fun ring(u: Double, start: Double, forward: Boolean): Coedge {
        val out = axis.x * cos(u) + axis.y * sin(u)
        val circle = Circle(Frame(out * MAJOR, out, axis.z), MINOR)
        val vertex = Vertex(circle.point(start))
        return Coedge(Edge(circle, start, start + 2 * PI, vertex, vertex), forward)
    }

    /** The wall from [from] to [to] round the axis, its rings starting at [start] round the tube, on a torus seamed at [seam]. */
    private fun wall(from: Double, to: Double, start: Double = 0.0, seam: Double = -PI): Face = Face(
        Torus(axis, MAJOR, MINOR, seam),
        true,
        listOf(Loop(listOf(ring(from, start, forward = false))), Loop(listOf(ring(to, start, forward = true)))),
        FaceName("bend"),
    )

    private fun meshArea(mesh: FaceMesh): Double = (mesh.triangles.indices step 3).sumOf { i ->
        val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
        ((b - a) cross (c - a)).length / 2.0
    }

    private fun assertBent(face: Face, sweep: Double, what: String) {
        val exact = sweep * MAJOR * 2 * PI * MINOR
        val measured = face.area()
        assertTrue(abs(measured - exact) <= exact * 1e-9, "$what: the face measures $measured, its bend $exact")
        val mesh = Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single()
        val meshed = meshArea(mesh)
        assertTrue(meshed <= exact && meshed >= exact * (1.0 - 4.0 * CHORD / MINOR), "$what: mesh area $meshed, the face $exact")
        val outward = (mesh.triangles.indices step 3).count { i ->
            val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
            ((b - a) cross (c - a)) dot face.normalAt((a + b + c) / 3.0) > 0.0
        }
        assertTrue(outward == mesh.triangles.size / 3, "$what: $outward of ${mesh.triangles.size / 3} triangles face outward")
    }

    @Test
    fun aQuarterBendMeshesAndMeasures() = assertBent(wall(0.0, PI / 2), PI / 2, "quarter bend")

    @Test
    fun aBendAcrossTheAxisAngleSeamMeshesAndMeasures() = assertBent(wall(-PI / 3, PI / 4), 7 * PI / 12, "across u's seam")

    @Test
    fun aBendWhoseRingsStartOffTheTubesSeamMeshesAndMeasures() =
        assertBent(wall(0.3, 2.9, start = 1.0, seam = 0.4), 2.6, "rings off the seam")

    /** Most of the way round: the stretch the bend leaves out is the narrower, and the face lies the wider way. */
    @Test
    fun aBendMostOfTheWayRoundMeshesAndMeasures() = assertBent(wall(0.3, 4.9, start = 2.0), 4.6, "most of the way round")
}
