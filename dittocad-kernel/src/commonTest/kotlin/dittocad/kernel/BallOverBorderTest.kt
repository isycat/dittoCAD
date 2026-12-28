package dittocad.kernel

import dittocad.kernel.blend.RollingBall
import dittocad.kernel.blend.Section
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BallOverBorderTest {
    private val radius = 0.7
    private val span = PI / 3
    private val post = Solids.cylinder(radius, 1.0, "post").orThrow()
    private val top = post.edges.single { it.midpoint.z == 1.0 }
    private val circle = top.curve as Circle
    private val start = Vertex(circle.point(-span))
    private val end = Vertex(circle.point(span))
    private val rim = Edge(circle, -span, span, start, end)
    private val rest = Edge(circle, span, TWO_PI - span, end, start)

    private fun postFaces(): List<Face> {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val net = listOf(-1.0, 0.0).map { x -> listOf(-1.0, 1.0).map { y -> Vec3(x, y, 1.0) } }
        val shelf = BSplineSurface(1, 1, knots, knots, net)
        return post.faces.map { face ->
            val loops = face.loops.map { loop ->
                val use = loop.coedges.singleOrNull { it.edge === top }
                if (use == null) loop else Loop(listOf(Coedge(rim, use.forward), Coedge(rest, use.forward)))
            }
            if (top in face.edges && face.edges.size == 1) {
                Face(shelf, true, loops, face.name)
            } else {
                Face(face.surface, face.forward, loops, face.name)
            }
        }
    }

    private fun rolled(body: Body, size: Double) =
        RollingBall(rim, body.usesOf.getValue(rim), Section.Round(size, size, null), "rim", Tolerance.DEFAULT)

    @Test
    fun aBallJustSmallerThanThePostStaysOnItsSideOfTheAxis() {
        val body = Body(postFaces())
        for (size in listOf(0.65, 0.69, 0.695, 0.699)) {
            val ball = rolled(body, size)
            for (angle in listOf(-span, 0.0, span)) {
                val radial = Vec3(cos(angle), sin(angle), 0.0)
                val centre = radial * (radius - size) + Vec3.Z * (1.0 - size)
                val at = ball.path.parameter(centre)
                assertTrue(ball.path.point(at).distanceTo(centre) < Tolerance.DEFAULT.linear)
                assertTrue(ball.firstContact.point(at).distanceTo(centre + Vec3.Z * size) < Tolerance.DEFAULT.linear)
                assertTrue(ball.secondContact.point(at).distanceTo(centre + radial * size) < Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun onlyTheRimDeterminesHowFarTheBallIsFollowed() {
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (4.0 * it), "box$it").faces }
            val body = Body(postFaces() + boxes)
            val before = TracingWork.walkSteps
            val ball = rolled(body, 0.69)
            assertTrue(ball.path.point(ball.path.parameter(ball.nearCentre)).distanceTo(ball.nearCentre) < Tolerance.DEFAULT.linear)
            TracingWork.walkSteps - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
