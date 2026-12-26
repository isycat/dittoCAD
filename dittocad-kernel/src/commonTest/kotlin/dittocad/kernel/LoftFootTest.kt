package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoftFootTest {
    private fun standing(): Body {
        val foot = LoftSection.Planar(Profile.rectangle(30.0, 30.0, Vec2(-15.0, -15.0)), Frame.WORLD)
        val top = LoftSection.Planar(Profile.circle(8.0), Frame(Vec3.Z * 30.0, Vec3.X, Vec3.Y))
        val loft = Solids.loft(listOf(foot, top), "loft").orThrow()
        val base = Profile.rectangle(60.0, 60.0, Vec2(-30.0, -30.0))
        val block = Solids.extrude(base, Frame(Vec3.Z * -10.0, Vec3.X, Vec3.Y), 10.0, "block").orThrow()
        return Booleans.union(block, loft).orThrow()
    }

    private fun rounded(body: Body): Body {
        val top = body.facesCalled(FaceName("loft.end")).single()
        val walls = top.edges.flatMap(body::facesOn).filter { it.surface is BSplineSurface }
        val edges = walls.flatMap { it.edges }.filter { edge -> edge.midpoint.z == 0.0 }
        assertEquals(4, edges.size)
        return Blends.fillet(body, edges, 3.0, "round").orThrow()
    }

    @Test
    fun theFourRoundsMeetOnTheFloorBeyondTheCorners() {
        val part = standing()
        val made = rounded(part)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(part), Tolerance.DEFAULT))
        assertEquals(part.faces.size + 4, made.faces.size)
        val change = made.properties.volume - part.properties.volume
        assertTrue(change > 0.0)
        val pipes = made.faces.mapNotNull { it.surface as? Pipe }
        assertEquals(4, pipes.size)
        pipes.forEach { assertNear(3.0, it.radius) }
        val floor = made.facesCalled(FaceName("block.top")).single()
        val rails = floor.edges.filter { edge -> made.facesOn(edge).any { it.surface is Pipe } }
        assertEquals(4, rails.size)
        rails.forEach { edge ->
            val corner = edge.startVertex.position
            assertTrue(abs(corner.x) > 15.0 && abs(corner.y) > 15.0)
            assertNear(0.0, corner.z)
        }
        val cap = made.facesCalled(FaceName("loft.end")).single()
        assertEquals(4, cap.edges.size)
        cap.edges.forEach { edge -> assertNear(8.0, (edge.midpoint - Vec3.Z * 30.0).length) }
    }

    @Test
    fun distantBoxesAddNoSurfaceMeetings() {
        val counts = listOf(10, 1000).map { count ->
            val part = standing()
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (60.0 + 2.0 * it), "far$it").faces }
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
