package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BallSlots
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BallSlotsTest {
    private val fit = Tolerance.DEFAULT

    private fun slottedBall(): Body {
        val start = Vec2(0.0, -8.0)
        val path = listOf(
            Segment.LineTo(Vec2(2.0, -8.0)),
            Segment.LineTo(Vec2(2.0, -4.0)),
            Segment.ArcTo(Vec2(2.4, -3.2), Vec2(3.0, -4.0), false),
            Segment.ArcTo(Vec2(0.0, 4.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, path))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val shaft = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "shaft").orThrow()
        val frame = Frame(Vec3(-4.5, -1.0, 0.0), -Vec3.X, Vec3.Z)
        val slot = Solids.extrude(Profile.circle(2.0), frame, 2.0, "slot").orThrow()
        return Booleans.subtract(shaft, slot).orThrow()
    }

    private fun shoulder(cap: List<Segment>): Body {
        val start = Vec2(0.0, -8.0)
        val stem = listOf(
            Segment.LineTo(Vec2(2.0, -8.0)),
            Segment.LineTo(Vec2(2.0, -4.0)),
            Segment.ArcTo(Vec2(3.0, -3.0), Vec2(3.0, -4.0), false),
            Segment.LineTo(Vec2(4.0, -3.0)),
        )
        val profile = Profile(ProfileLoop.Path(start, stem + cap + Segment.LineTo(start)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "shoulder").orThrow()
    }

    @Test
    fun onlyTheSeatOfTheBallKeepsTheTangentCircle() {
        val top = Vec2(0.0, 5.0)
        val ball = shoulder(listOf(Segment.ArcTo(top, Vec2(0.0, 0.0), true)))
        val boss = shoulder(listOf(Segment.LineTo(Vec2(4.0, 5.0)), Segment.LineTo(top)))
        for (part in listOf(ball, boss)) {
            val seat = part.faces.single { it.surface is Plane && it.loops.size == 2 }
            val inner = seat.loops.minBy { (it.coedges.single().edge.curve as Circle).radius }
            val counts = listOf(10, 1000).map { count ->
                val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
                val body = Body(part.faces + boxes)
                var seen = 0
                val slots = BallSlots(emptySet(), fit) { edge ->
                    seen++
                    body.facesOn(edge)
                }
                assertEquals(part === ball, slots.followsRound(seat, inner))
                seen
            }
            assertEquals(listOf(2, 2), counts)
        }
    }

    @Test
    fun onlyTheClosedRoundLimitsTheBall() {
        val body = slottedBall()
        val ball = body.faces.single { it.surface is Sphere }
        val round = body.faces.single { it.surface is Torus }
        val slots = BallSlots(emptySet(), fit, body::facesOn)
        val rim = assertNotNull(slots.neck(ball)).edge.curve as Circle
        assertNear(2.4, rim.radius)
        assertNear(-3.2, rim.frame.origin.z)
        assertNull(BallSlots(setOf(round.name), fit, body::facesOn).neck(ball))
    }

    @Test
    fun openingOneSideClipsTheWallToTheInnerSphere() {
        val part = slottedBall()
        val bottom = part.faces.single { it.surface is Cylinder && !it.forward }
        val side = part.facesBeside(bottom).single { it.surface is Plane && it.bounds.max.y < 0.0 }
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(part.faces + boxes)
            var seen = 0
            val slots = BallSlots(setOf(side.name), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val (covered, wall) = assertNotNull(slots.wall(body, bottom, 0.5))
            assertEquals(listOf(bottom), covered)
            assertNear(-1.0, wall.bounds.min.y)
            assertNear(1.5, wall.bounds.max.y)
            assertNear(3.5, (wall.faces.single { it.surface is Sphere }.surface as Sphere).radius)
            assertTrue(checkedProperties(wall).volume > 0.0)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
