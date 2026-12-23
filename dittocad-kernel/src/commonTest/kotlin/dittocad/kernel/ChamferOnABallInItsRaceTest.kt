package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ball a little larger than the groove of the ring it runs in, joined to it along a strip, its short edges with the
 * ring's bore drawn as arcs that keep to the two faces no further than they run, as a file draws them. A chamfer
 * between ball and groove runs those edges on along the faces' whole meeting, a closed curve: it ran round it the way
 * the curve was traced and not the way the edge ran, so the ball and the bore took the long way round.
 */
class ChamferOnABallInItsRaceTest {
    private fun raced(): Body {
        val low = Frame(Vec3(0.0, 0.0, -HALF), Vec3.X, Vec3.Y)
        val ring = Booleans.subtract(
            Solids.cylinder(8.0, 2 * HALF, "ring", low).orThrow(),
            Solids.cylinder(7.0, 2 * HALF, "bore", low).orThrow(),
        ).orThrow()
        val groove = Solids.revolve(
            Profile.circle(1.28355, Vec2(TRACK, 0.0)),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "groove",
        ).orThrow()
        val sphere = Sphere(Frame(Vec3(TRACK, 0.0, 0.0), Vec3.X, Vec3.Y), 1.284)
        val ball = Body(listOf(Face(sphere, true, emptyList(), FaceName("ball"))))
        return Booleans.union(Booleans.subtract(ring, groove).orThrow(), ball).orThrow()
    }

    private inline fun <reified A, reified B> Body.between(): List<Edge> = edges.filter { edge ->
        facesOn(edge).map { it.surface }.let { on -> on.any { it is A } && on.any { it is B } }
    }

    /** This edge as an arc through its ends and its middle, run from its start or, [turned], from its end. */
    private fun Edge.asArc(turned: Boolean): Edge {
        val (from, to) = if (turned) endVertex to startVertex else startVertex to endVertex
        val (a, b) = (midpoint - from.position) to (to.position - from.position)
        val normal = a cross b
        val centre = from.position + ((normal cross a) * (b dot b) + (b cross normal) * (a dot a)) / (2 * (normal dot normal))
        val out = (from.position - centre).normalized()
        val circle = Circle(Frame(centre, out, (normal cross out).normalized()), centre.distanceTo(from.position))
        return Edge(circle, 0.0, circle.parameter(to.position), from, to)
    }

    private fun Body.drawnAsArcs(turned: Boolean): Body {
        val arcs = between<Sphere, Cylinder>().associateWith { it.asArc(turned) }
        val redrawn = { use: Coedge -> arcs[use.edge]?.let { Coedge(it, use.forward != turned) } ?: use }
        return Body(faces.map { face -> Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.map(redrawn)) }, face.name) })
    }

    @Test
    fun theEdgesBesideTheChamferRunOnTheWayTheyRan() {
        val body = raced()
        val expected = Blends.chamfer(body, body.between<Sphere, Torus>().take(1), SIZE, "c").orThrow()
        val filled = checkedProperties(expected).volume - checkedProperties(body).volume
        listOf(false, true).forEach { turned ->
            val drawn = body.drawnAsArcs(turned)
            drawn.between<Sphere, Torus>().forEach { rim ->
                val made = Blends.chamfer(drawn, listOf(rim), SIZE, "c").orThrow()
                assertEquals(filled, checkedProperties(made).volume - checkedProperties(drawn).volume, 1e-5)
            }
        }
        assertTrue(filled > 0.0 && filled < SIZE * SIZE * SIZE, "a sliver between ball and groove is filled")
    }

    private companion object {
        const val TRACK = 6.0
        const val HALF = 1.4
        const val SIZE = 0.5
    }
}
