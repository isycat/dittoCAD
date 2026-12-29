package dittocad.kernel

import dittocad.kernel.check.canFollow
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Trace
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewCrossingTest {
    private val face = box(4.0, 3.0, 2.0).faces.first { it.surface is Plane }

    private fun crossing(points: List<Double>): Edge {
        val trace = Trace(points.map { Vec3.X * it }, List(points.size) { Vec3.X }, false, List(points.lastIndex) { 0.0 })
        val curve = IntersectionCurve(Plane(Frame.WORLD), Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), trace)
        return Edge(curve, 0.0, curve.knots.last(), Vertex(trace.points.first()), Vertex(trace.points.last()))
    }

    @Test
    fun aTraceThatFoldsBetweenItsEndsCannotBeFollowedOnEitherFace() {
        val ahead = crossing(listOf(0.0, 1.0, 2.0, 3.0))
        val back = crossing(listOf(0.0, 2.0, 1.0, 3.0))
        val beyond = Edge(ahead.curve, 0.0, 4.0, ahead.startVertex, Vertex(Vec3.X * 4.0))
        for (forward in listOf(false, true)) {
            assertTrue(face.canFollow(Coedge(ahead, forward)))
            assertFalse(face.canFollow(Coedge(back, forward)))
            assertFalse(face.canFollow(Coedge(beyond, forward)))
        }
    }
}
