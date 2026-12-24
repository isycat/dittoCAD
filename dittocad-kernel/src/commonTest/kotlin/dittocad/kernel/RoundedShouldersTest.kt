package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundedShoulders
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoundedShouldersTest {
    private fun seat(neck: Double, hole: Double): Body {
        val start = Vec2(hole, 0.0)
        val path = listOf(
            Segment.LineTo(Vec2(9.0, 0.0)),
            Segment.LineTo(Vec2(9.0, 3.0)),
            Segment.LineTo(Vec2(6.0, 3.0)),
            Segment.ArcTo(Vec2(5.0, 4.0), Vec2(6.0, 4.0), false),
            Segment.LineTo(Vec2(neck, 8.0)),
            Segment.LineTo(Vec2(3.0, 8.0)),
            Segment.LineTo(Vec2(3.0, 5.0)),
            Segment.ArcTo(Vec2(2.0, 4.0), Vec2(2.0, 5.0), false),
            Segment.LineTo(Vec2(hole, 4.0)),
            Segment.LineTo(start),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val profile = Profile(ProfileLoop.Path(start, path))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "seat").orThrow()
    }

    private class Picks(body: Body) {
        val plane = body.faces.single { (it.surface as? Plane)?.frame?.origin?.z == 3.0 }
        val rim = plane.loops.single { (it.coedges.single().edge.curve as Circle).radius == 6.0 }
        val bore = body.faces.single { !it.forward && (it.surface as? Cylinder)?.radius == 3.0 }
        val foot = bore.edges.single { it.midpoint.z == 5.0 }
    }

    @Test
    fun eachRoundedShoulderReadsOnlyItsTwoRings() {
        val seat = seat(neck = 5.0, hole = 0.0)
        val pick = Picks(seat)
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "far$it").faces }
            val group = Body(seat.faces + far)
            var seen = 0
            val shoulders = RoundedShoulders(emptySet(), Tolerance.DEFAULT) { edge ->
                seen++
                group.facesOn(edge)
            }
            assertTrue(shoulders.keepsRim(pick.plane, pick.rim))
            val rimCount = seen
            assertTrue(shoulders.endsBore(pick.bore, pick.foot))
            rimCount to (seen - rimCount)
        }
        assertEquals(listOf(2 to 2, 2 to 2), counts)
    }

    @Test
    fun openingTheFloorKeepsTheStopUntilTheRoundIsRemoved() {
        val seat = seat(neck = 5.0, hole = 0.0)
        val pick = Picks(seat)
        val cylinder = pick.bore.surface as Cylinder
        val round = seat.facesOn(pick.foot).single { it !== pick.bore }
        val floor = seat.facesOn(round.edges.single { it !== pick.foot }).single { it !== round }
        val openFloor = RoundedShoulders(setOf(floor.name), Tolerance.DEFAULT, seat::facesOn)
        val openRound = RoundedShoulders(setOf(round.name), Tolerance.DEFAULT, seat::facesOn)
        assertEquals(listOf(5.0), openFloor.stops(pick.bore, cylinder))
        assertEquals(emptyList(), openRound.stops(pick.bore, cylinder))
    }

    @Test
    fun aTaperBeyondTheRimAndAPiercedFloorAreNotClosedShoulders() {
        val seat = seat(neck = 4.0, hole = 1.0)
        val pick = Picks(seat)
        val shoulders = RoundedShoulders(emptySet(), Tolerance.DEFAULT, seat::facesOn)
        assertFalse(shoulders.keepsRim(pick.plane, pick.rim))
        assertFalse(shoulders.endsBore(pick.bore, pick.foot))
    }
}
