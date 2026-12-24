package dittocad.kernel

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.tubeBranches
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GuidedTraceTest {
    @Test
    fun aShallowCutAcrossARingFollowsTheRingAtEitherRadius() {
        val work = listOf(10.0, 1000.0).map { radius ->
            val ring = Torus(Frame.WORLD, radius, 1.0)
            val along = Vec3(radius, 0.0, 0.25).normalized()
            val plane = Plane(Frame(Vec3.ZERO, along, Vec3.Y))
            val before = TracingWork.gradients
            val curves = tubeBranches(plane, ring, Tolerance.DEFAULT).curves
            val taken = TracingWork.gradients - before
            assertEquals(2, curves.size)
            val knots = curves.sumOf { curve ->
                val branch = assertIs<IntersectionCurve>(curve)
                assertTrue(branch.trace.closed)
                branch.trace.pieces.forEach { piece ->
                    val middle = branch.point((piece.from + piece.to) / 2)
                    assertTrue(abs(plane.signedDistance(middle)) < Tolerance.DEFAULT.linear)
                    assertTrue(abs(ring.signedDistance(middle)) < Tolerance.DEFAULT.linear)
                    val chord = (branch.point(piece.from) + branch.point(piece.to)) / 2.0
                    assertTrue(chord.distanceTo(middle) <= branch.errorBound)
                }
                branch.knots.size
            }
            // Each exact guide point needs both gradients for projection and once more for the two adjoining pieces and tangent.
            assertTrue(taken in 1L..4L * knots, "$taken gradients at $knots knots")
            knots
        }
        assertEquals(work.first(), work.last())
    }

    @Test
    fun anOpenGuideKeepsItsEndsAndDirection() {
        val ring = Torus(Frame.WORLD, 5.0, 1.0)
        val plane = Plane(Frame.WORLD)
        val quarter = Meeting(plane, ring).trace(0.0..PI / 2, false) { t -> Vec3(6.0 * cos(t), 6.0 * sin(t), 0.0) }
        assertNear(Vec3.X * 6.0, quarter.points.first())
        assertNear(Vec3.Y * 6.0, quarter.points.last())
        assertNear(Vec3.Y, quarter.tangents.first())
        assertNear(-Vec3.X, quarter.tangents.last())
        assertEquals(quarter.points.size - 1, quarter.pieces.size)
    }
}
