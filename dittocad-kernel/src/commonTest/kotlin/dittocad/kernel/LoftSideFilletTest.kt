package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoftSideFilletTest {
    private fun loft(): Body {
        val foot = LoftSection.Planar(Profile.rectangle(40.0, 30.0, Vec2(-20.0, -15.0)), Frame.WORLD)
        val top = LoftSection.Planar(Profile.circle(15.0), Frame(Vec3.Z * 20.0, Vec3.X, Vec3.Y))
        return Solids.loft(listOf(foot, top), "loft").orThrow()
    }

    private fun rounded(body: Body): Body {
        val top = body.facesCalled(FaceName("loft.end")).single().edges
        val base = body.facesCalled(FaceName("loft.start")).single().edges
        val sides = top.flatMap(body::facesOn).distinct()
        val edges = sides.flatMap { it.edges }.distinct() - base.toSet() - top.toSet()
        assertEquals(4, edges.size)
        return Blends.fillet(body, edges, 4.0, "round").orThrow()
    }

    @Test
    fun theFourRoundsNarrowToPointsOnTheTopCircle() {
        val part = loft()
        val made = rounded(part)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(part), Tolerance.DEFAULT))
        assertEquals(part.faces.size + 4, made.faces.size)
        assertTrue(made.properties.volume < part.properties.volume)
        val pipes = made.faces.mapNotNull { it.surface as? Pipe }
        assertEquals(4, pipes.size)
        pipes.forEach { assertNear(4.0, it.radius) }
        val cap = made.facesCalled(FaceName("loft.end")).single()
        assertEquals(4, cap.edges.size)
        cap.edges.forEach { edge -> assertNear(15.0, (edge.midpoint - Vec3.Z * 20.0).length) }
    }

    @Test
    fun distantBoxesAddNoSurfaceMeetings() {
        val counts = listOf(10, 1000).map { count ->
            val part = loft()
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
            val body = Body(part.faces + boxes)
            forgetLately()
            val before = TracingWork.meetings
            val made = rounded(body)
            val meetings = TracingWork.meetings - before
            assertEquals(body.faces.size + 4, made.faces.size)
            assertEquals(boxes.last(), made.faceCalled(boxes.last().name))
            meetings
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
