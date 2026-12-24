package dittocad.kernel

import dittocad.kernel.construct.NormalSteps
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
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
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class SlantedBandStepTest {
    /** A rod whose round side is parted by two slanted cuts, neither of which shows: the band between them ends in two ellipses. */
    private fun partedRod(): Body {
        val rod = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2.0)
        val ring = { height: Double, slope: Double ->
            val across = Vec3(1.0, 0.0, slope)
            val at = Vertex(Vec3(2.0, 0.0, height + 2.0 * slope))
            val frame = Frame(Vec3(0.0, 0.0, height), across.normalized(), Vec3.Y)
            val curve = if (slope == 0.0) Circle(frame, 2.0) else Ellipse(frame, 2.0 * across.length, 2.0)
            Edge(curve, 0.0, 2 * PI, at, at)
        }
        val rings = listOf(ring(0.0, 0.0), ring(3.0, 0.25), ring(7.0, -0.25), ring(10.0, 0.0))
        val bands = rings.zipWithNext().mapIndexed { i, (low, high) ->
            Face(rod, true, listOf(Loop(listOf(Coedge(low, true))), Loop(listOf(Coedge(high, false)))), FaceName("band$i"))
        }
        val foot =
            Face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), false, listOf(Loop(listOf(Coedge(rings.first(), false)))), FaceName("foot"))
        val top =
            Face(
                Plane(Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y)),
                true,
                listOf(Loop(listOf(Coedge(rings.last(), true)))),
                FaceName("top"),
            )
        return Body(bands + foot + top)
    }

    @Test
    fun aBandBetweenTwoSlantedEdgesStandsOnItsOwnEdges() {
        val body = partedRod()
        assertNear(40 * PI, checkedProperties(body).volume)
        val picked = body.faces.single { it.name == FaceName("band1") }
        for (distance in listOf(0.5, -0.5)) {
            val result = assertNotNull(NormalSteps(body, picked, Tolerance.DEFAULT).moved(distance))
            val radius = 2.0 + distance
            // The band is 4 high on the average round the rod, and its walls stand square to it.
            assertNear(4 * PI * (radius * radius - 4.0), checkedProperties(result).volume - body.properties.volume)
            body.faces.filter { it !== picked }.forEach { assertSame(it, result.faceCalled(it.name)) }
        }
    }
}
