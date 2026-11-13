package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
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
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CHORD = 0.02
private const val MAJOR = 6.05
private const val MINOR = 0.1

/**
 * A fillet far thinner than the ring it runs round, as Wabeco's feed pinions have (report 382): its torus face meshed
 * into triangles so long round the ring that the ring's own sag tilted them off the tube, the mesh 7.9 % larger than
 * the face and two of its triangles facing backwards.
 */
class ThinTorusMeshTest {
    private fun around(u: Double) = Vec3(cos(u), sin(u), 0.0)

    private fun point(u: Double, v: Double) = around(u) * MAJOR + (around(u) * cos(v) + Vec3.Z * sin(v)) * MINOR

    private fun tube(u: Double) = Circle(Frame(around(u) * MAJOR, around(u), Vec3.Z), MINOR)

    private fun ring(v: Double) = Circle(Frame(Vec3(0.0, 0.0, MINOR * sin(v)), Vec3.X, Vec3.Y), MAJOR + MINOR * cos(v))

    /** The quarter of the tube facing the axis and below, half round the ring. */
    private val fillet: Face = run {
        val (low, high) = PI to 1.5 * PI
        val (a, b, c, d) = listOf(point(0.0, low), point(PI, low), point(PI, high), point(0.0, high)).map(::Vertex)
        val loop = Loop(
            listOf(
                Coedge(Edge(ring(low), 0.0, PI, a, b), true),
                Coedge(Edge(tube(PI), low, high, b, c), true),
                Coedge(Edge(ring(high), 0.0, PI, d, c), false),
                Coedge(Edge(tube(0.0), low, high, a, d), false),
            ),
        )
        Face(Torus(Frame.WORLD, MAJOR, MINOR, PI / 4), true, listOf(loop), FaceName("fillet"))
    }

    @Test
    fun aThinFilletMeshesWithinItsAreaAndFacesOutward() {
        val exact = MINOR * PI * (MAJOR * PI / 2 - MINOR)
        assertEquals(exact, fillet.area(), exact * 1e-9)
        val mesh = Tessellator(CHORD).mesh(Body(listOf(fillet))).orThrow().faces.single()
        val triangles = mesh.triangles.asList().chunked(3).map { corners -> corners.map(mesh.positions::get) }
        val meshed = triangles.sumOf { (p, q, r) -> ((q - p) cross (r - p)).length / 2 }
        // A chord across the tube sags the tolerance at most: it spans up to 2θ round it and keeps sin θ / θ of its arc.
        val half = acos(1.0 - CHORD / MINOR)
        assertTrue(meshed in exact * sin(half) / half..exact, "the mesh covers $meshed of the face's $exact")
        val backwards = triangles.count { (p, q, r) -> (((q - p) cross (r - p)) dot fillet.normalAt((p + q + r) / 3.0)) < 0.0 }
        assertEquals(0, backwards, "triangles facing backwards")
    }
}
