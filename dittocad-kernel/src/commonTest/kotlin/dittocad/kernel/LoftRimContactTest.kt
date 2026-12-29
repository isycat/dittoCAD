package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TraceWork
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

class LoftRimContactTest {
    private fun loft(radius: Double = 15.0): Body {
        val foot = LoftSection.Planar(Profile.rectangle(40.0, 30.0, Vec2(-20.0, -15.0)), Frame.WORLD)
        val top = LoftSection.Planar(Profile.circle(radius), Frame(Vec3.Z * 20.0, Vec3.X, Vec3.Y))
        return Solids.loft(listOf(foot, top), "loft").orThrow()
    }

    private fun rounded(body: Body): Body {
        val edges = body.facesCalled(FaceName("loft.end")).single().edges
        assertEquals(4, edges.size)
        return Blends.filletMade(body, edges, 4.0, "round").orThrow()
    }

    @Test
    fun unequalContactsOnTheCircularRimMeetOnTheTracedPaths() {
        val part = loft()
        val made = rounded(part)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(part.faces.size + 4, made.faces.size)
        assertTrue(made.properties.volume < part.properties.volume)
        val pipes = made.faces.mapNotNull { it.surface as? Pipe }
        assertEquals(4, pipes.size)
        pipes.forEach { assertNear(4.0, it.radius) }
    }

    @Test
    fun distantBoxesAddNoSurfaceMeetings() = checkWork(15.0) { TracingWork.meetings }

    @Test
    fun aTightRimKeepsTheSeamOnTheOutsideOfTheBend() = checkWork(8.0) { TraceWork.ringPieces }

    @Test
    fun volumeFollowsTheSeamsWithoutIntegratingEveryTraceKnot() {
        // Each count starts with nothing kept of what was asked lately: the seams are traced again from the same state,
        // so the two counts differ only by the distant boxes. Fillets that earlier tests of the same thread made left
        // answers that the first rounding reused, and in the browser that made 3,821 pieces against 3,813.
        val counts = listOf(10, 1000).map { count ->
            forgetLately()
            val part = loft(8.0)
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
            val stock = Body(part.faces + boxes)
            val made = rounded(stock)
            val seams = made.edges.mapNotNull { it.curve as? TouchingBranch }
            forgetLately()
            val before = MeasureWork.pieces
            val volume = MassProperties.taken(stock, made, part.bounds)
            val pieces = MeasureWork.pieces - before
            assertNear(44.29347263019554, volume)
            assertTrue(pieces > 0 && pieces < seams.sumOf { it.joins.size })
            pieces
        }
        assertEquals(counts.first(), counts.last())
    }

    private fun checkWork(radius: Double, work: () -> Long) {
        val counts = listOf(10, 1000).map { count ->
            val part = loft(radius)
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
            val body = Body(part.faces + boxes)
            forgetLately()
            val before = work()
            val made = rounded(body)
            val done = work() - before
            assertEquals(body.faces.size + 4, made.faces.size)
            assertEquals(boxes.last(), made.faceCalled(boxes.last().name))
            val local = Body(made.faces - boxes.toSet())
            assertEquals(emptyList(), BodyCheck.findings(local))
            val pipes = local.faces.mapNotNull { it.surface as? Pipe }
            assertEquals(4, pipes.size)
            pipes.forEach { assertNear(4.0, it.radius) }
            done
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
