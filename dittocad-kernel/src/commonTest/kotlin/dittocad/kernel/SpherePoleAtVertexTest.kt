package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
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
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A sphere's face with a pole at one of its vertices: half a ball less a cap round +x, bounded by a half circle round the
 * cap's hole and two arcs of a great circle meeting at -x, the sphere's poles on the x axis. A turned ball's halves meet
 * so (the wabeco file's "Révolution1", report 338). The importer frames such faces through the hole instead, so neither
 * pole is on them. The kernel holds a pole at a vertex whichever way the pole axis points: the side of the sphere's
 * parameters at the pole, which no edge runs along, is measured and meshed from the edge arriving to the edge leaving.
 */
class SpherePoleAtVertexTest {
    private val radius = 16.0
    private val across = 14.38749456993816
    private val rimRadius = sqrt(radius * radius - across * across)

    private fun half(sphere: Sphere): Body {
        val (a, b, c) = listOf(Vec3(across, rimRadius, 0.0), Vec3(across, -rimRadius, 0.0), Vec3(-radius, 0.0, 0.0)).map(::Vertex)
        val rim = Edge(Circle(Frame(Vec3(across, 0.0, 0.0), Vec3.Z, Vec3.Y), rimRadius), PI / 2, 3 * PI / 2, a, b)
        val gap = asin(rimRadius / radius)
        val below = Edge(Circle(Frame(Vec3.ZERO, Vec3.Y, Vec3.X), radius), PI / 2 + gap, 3 * PI / 2, b, c)
        val above = Edge(Circle(Frame.WORLD, radius), gap, PI, a, c)
        return Body(
            listOf(
                Face(sphere, true, listOf(Loop(listOf(Coedge(rim, true), Coedge(below, true), Coedge(above, false)))), FaceName("half")),
            ),
        )
    }

    private val area = 2 * PI * radius * radius - PI * radius * (radius - across)

    @Test
    fun aPoleAtAVertexHoldsItsAreaAndMeshes() {
        listOf(Vec3.X, -Vec3.X).forEach { pole ->
            val body = half(Sphere(Frame.fromZ(Vec3.ZERO, pole, Vec3(0.0, 0.0, 1.0)), radius))
            assertEquals(area, MassProperties.of(body).area, 1e-6, "the area with the pole axis along $pole")
            assertNear(area, meshArea(body), 2e-3, "the mesh's area with the pole axis along $pole")
        }
    }

    /** The part of a sphere about z from the meridian at [from] round to that at [to], pole to pole: both poles are its corners. */
    private fun lune(from: Double, to: Double, forward: Boolean): Body {
        val sphere = Sphere(Frame.WORLD, radius)
        val (south, north) = Vertex(Vec3(0.0, 0.0, -radius)) to Vertex(Vec3(0.0, 0.0, radius))
        val meridian = { u: Double ->
            Edge(Circle(Frame(Vec3.ZERO, Vec3(cos(u), sin(u), 0.0), Vec3.Z), radius), -PI / 2, PI / 2, south, north)
        }
        val loop = listOf(Coedge(meridian(to), true), Coedge(meridian(from), false))
        val stored = if (forward) loop else loop.asReversed().map { Coedge(it.edge, !it.forward) }
        return Body(listOf(Face(sphere, forward, listOf(Loop(stored)), FaceName("lune"))))
    }

    @Test
    fun aLuneFromPoleToPoleHoldsItsAreaAndMeshes() {
        // A narrow lune, the wide one that is the rest of the sphere, and the narrow one seen from inside.
        listOf(Triple(0.3, 1.3, true), Triple(1.3, 0.3, true), Triple(0.3, 1.3, false)).forEach { (from, to, forward) ->
            val body = lune(from, to, forward)
            val exact = 2 * radius * radius * (if (to > from) to - from else 2 * PI + to - from)
            assertEquals(exact, abs(MassProperties.of(body).area), 1e-6, "the area from $from to $to, forward $forward")
            assertNear(exact, meshArea(body), 2e-3, "the mesh's area from $from to $to, forward $forward")
        }
    }

    /** Half a sphere about z, bounded by one whole great circle through both poles: the edge passes through them, with no vertex there. */
    private fun halfThroughThePoles(forward: Boolean): Body {
        val sphere = Sphere(Frame.WORLD, radius)
        val start = 0.3
        val vertex = Vertex(Vec3(0.0, cos(start), sin(start)) * radius)
        val circle = Edge(Circle(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), radius), start, start + 2 * PI, vertex, vertex)
        return Body(listOf(Face(sphere, forward, listOf(Loop(listOf(Coedge(circle, forward)))), FaceName("half"))))
    }

    @Test
    fun anEdgeThroughBothPolesHoldsItsAreaAndMeshes() {
        listOf(true, false).forEach { forward ->
            val body = halfThroughThePoles(forward)
            val exact = 2 * PI * radius * radius
            assertEquals(exact, abs(MassProperties.of(body).area), 1e-6, "the area, forward $forward")
            assertNear(exact, meshArea(body), 2e-3, "the mesh's area, forward $forward")
            // The half with x above 0, whichever way it is seen.
            val centre = Tessellator(0.02).mesh(body).orThrow().faces.single().positions.reduce(Vec3::plus)
            assertTrue(centre.x > 0.0, "the mesh lies where x is above 0, forward $forward")
        }
    }

    private fun meshArea(body: Body): Double = Tessellator(0.02).mesh(body).orThrow().faces.sumOf { face ->
        (face.triangles.indices step 3).sumOf { t ->
            val (a, b, c) = (0 until 3).map { face.positions[face.triangles[t + it]] }
            ((b - a) cross (c - a)).length / 2
        }
    }
}
