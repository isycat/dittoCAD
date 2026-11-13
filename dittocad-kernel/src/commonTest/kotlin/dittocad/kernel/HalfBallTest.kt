package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val RADIUS = 1.1

/**
 * Half a ball, bounded by the great circle through its poles, on a sphere framed a rounding off square as an assembly's
 * placement leaves it (a public RC buggy file's balls): the circle passes its poles a rounding off its quarters, and the
 * half measures half the ball whichever way it faces, not a twelfth more or less.
 */
class HalfBallTest {
    @Test
    fun halfABallFramedARoundingOffSquareMeasuresHalf() {
        val frame = Frame(
            Vec3(-5.55111512312578E-16, 1.467830723281, -4.51751845240198),
            Vec3(1.0, -5.823541592445465E-17, -1.8921833652170728E-17),
            Vec3(3.0814879110195774E-33, 0.30901699437494695, -0.9510565162951538),
        )
        val meridian = Circle(Frame(frame.origin, frame.x, frame.z), RADIUS)
        val at = Vertex(meridian.point(0.0))
        val edge = Edge(meridian, 0.0, 2 * PI, at, at)
        val half = 2 * PI * RADIUS * RADIUS
        listOf(true, false).forEach { forward ->
            listOf(true, false).forEach { along ->
                val face = Face(Sphere(frame, RADIUS), forward, listOf(Loop(listOf(Coedge(edge, along)))), FaceName("half"))
                assertTrue(abs(face.area() - half) <= half * 1e-12, "facing $forward, run $along: ${face.area()}, half the ball $half")
            }
        }
    }
}
