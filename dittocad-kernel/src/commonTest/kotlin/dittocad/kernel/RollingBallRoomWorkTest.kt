package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.RollingBall
import dittocad.kernel.blend.RollingBallWork
import dittocad.kernel.blend.Section
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * [RollingBall.requireRoom] queries each face's edge tree within the ball's swept box instead of testing every edge of
 * both faces, so room checks do not grow with unrelated holes on the same face while nearby crowding edges still fail.
 */
class RollingBallRoomWorkTest {
    private fun plateWithHoles(holes: Int, extraHoles: List<ProfileLoop> = emptyList()): Pair<Body, Edge> {
        val outer = ProfileLoop.Path(
            Vec2(5.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(400.0, 0.0)),
                Segment.LineTo(Vec2(400.0, 400.0)),
                Segment.LineTo(Vec2(0.0, 400.0)),
                Segment.LineTo(Vec2(0.0, 5.0)),
                Segment.ArcTo(Vec2(5.0, 0.0), Vec2(5.0, 5.0), counterclockwise = true),
            ),
        )
        val distant = (0 until holes).map { i ->
            ProfileLoop.Round(Vec2(30.0 + (i % 35) * 10.0, 15.0 + (i / 35) * 10.0), 1.0)
        }
        val body = Solids.extrude(Profile(outer, extraHoles + distant), Frame.WORLD, 10.0, "plate").orThrow()
        val top = checkNotNull(body.faceCalled(FaceName("plate.top")))
        val arc = top.edges.single { !it.isClosed && it.curve is Circle }
        return body to arc
    }

    @Test
    fun roomChecksStayBoundedAcrossManyHolesOnSameFace() {
        val counts = listOf(10, 1000).map { holes ->
            val (body, arc) = plateWithHoles(holes)
            val before = RollingBallWork.roomChecks
            val made = Blends.fillet(body, listOf(arc), 0.5, "f").orThrow()
            assertTrue(made.faces.size > body.faces.size, "the arc fillet was made")
            RollingBallWork.roomChecks - before
        }
        assertEquals(counts[0], counts[1], "requireRoom checks do not grow between 10 and 1,000 unrelated holes on the same face")
    }

    @Test
    fun crowdingHoleOnSameFaceIsStillRefused() {
        val crowding = ProfileLoop.Round(Vec2(2.0, 2.0), 0.5)
        val (body, arc) = plateWithHoles(10, listOf(crowding))
        val uses = checkNotNull(body.usesOf[arc])
        val outcome = outcomeOf { RollingBall(arc, uses, Section.Round(0.5), "f", Tolerance.DEFAULT).requireRoom() }
        val failed = assertIs<Outcome.Failed>(outcome)
        assertEquals(FailureKind.INVALID_INPUT, failed.failure.kind)
        assertEquals("the fillet is too large for this edge: its ball reaches 1 edge(s) beside it", failed.failure.message)
    }
}
