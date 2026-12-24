package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FullRounds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A full round has no radius apart from its walls: given another radius, its walls move with it, each as far as the
 * radius changes, the round about the same axis, so the wall it rounds is twice its radius thick, or the slot it ends
 * twice its radius wide. A rib's leaning walls keep their lean.
 */
class FullRoundResizedTest {
    /** [body] with its one round of [from] made [to]: sound, the round's axis where it was and every face named as it was. */
    private fun resized(body: Body, from: Double, to: Double): Body {
        val round = body.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - from) < 1e-9 } == true }
        assertTrue(FullRounds.isFull(body, round.name), "a full round")
        val made = Rounds.resize(body, setOf(round.name), to).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        val after = made.faces.single { it.name == round.name }.surface as Cylinder
        assertNear(to, after.radius, what = "the radius:")
        val axis = (round.surface as Cylinder).frame
        assertNear(0.0, (after.frame.origin - axis.origin).cross(axis.z).length, relative = 1.0, what = "the axis where it was:")
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        return made
    }

    /** A 40 by 60 by 4 plate with a slot [half] each side of x 0 cut into it from y 0, its end a half circle about y 43. */
    private fun slotted(half: Double): Body {
        val plate = box(40.0, 60.0, 4.0, Vec3(-20.0, 0.0, 0.0), "plate")
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(-half, -1.0),
                listOf(
                    Segment.LineTo(Vec2(half, -1.0)),
                    Segment.LineTo(Vec2(half, 43.0)),
                    Segment.ArcTo(Vec2(-half, 43.0), Vec2(0.0, 43.0), true),
                    Segment.LineTo(Vec2(-half, -1.0)),
                ),
            ),
        )
        val slot = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), 6.0, "slot").orThrow()
        return Booleans.subtract(plate, slot).orThrow()
    }

    private fun slotVolume(half: Double): Double = 40.0 * 60.0 * 4.0 - (2.0 * half * 43.0 + PI * half * half / 2.0) * 4.0

    @Test
    fun aSlotsRoundEndMadeLargerWidensTheSlot() {
        val made = resized(slotted(10.0), 10.0, 14.0)
        assertNear(slotVolume(14.0), checkedProperties(made).volume, what = "the volume:")
    }

    @Test
    fun aSlotsRoundEndMadeSmallerNarrowsTheSlot() {
        val made = resized(slotted(10.0), 10.0, 6.0)
        assertNear(slotVolume(6.0), checkedProperties(made).volume, what = "the volume:")
    }

    private val lean = 7.0 * PI / 180.0
    private val middle = 20.0
    private val length = 30.0

    /** A rib along -y whose walls lean in by [lean] up to one round across its top of [radius] about z [middle]. */
    private fun rib(radius: Double): Body {
        val touch = Vec2(radius * cos(lean), middle + radius * sin(lean))
        val foot = touch.x + touch.y * tan(lean)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(-foot, 0.0),
                listOf(
                    Segment.LineTo(Vec2(foot, 0.0)),
                    Segment.LineTo(touch),
                    Segment.ArcTo(Vec2(-touch.x, touch.y), Vec2(0.0, middle), true),
                    Segment.LineTo(Vec2(-foot, 0.0)),
                ),
            ),
        )
        return Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), length, "rib").orThrow()
    }

    @Test
    fun aLeaningRibsFullRoundMadeLargerThickensTheRibItsWallsLeaningAsBefore() {
        val made = resized(rib(2.5), 2.5, 3.5)
        assertNear(checkedProperties(rib(3.5)).volume, checkedProperties(made).volume, what = "the volume:")
    }

    @Test
    fun aLeaningRibsFullRoundMadeSmallerThinsTheRib() {
        val made = resized(rib(2.5), 2.5, 1.5)
        assertNear(checkedProperties(rib(1.5)).volume, checkedProperties(made).volume, what = "the volume:")
    }

    /** [rib] of [radius] on a pad 12.8 wide, its feet filleted onto the pad at 1. */
    private fun onAPad(radius: Double): Body {
        val pad = box(12.8, length, 5.0, Vec3(-6.4, -length, -5.0), "pad")
        val stood = Booleans.union(rib(radius), pad).orThrow()
        val feet = stood.edges.filter { edge ->
            edge.bounds.size.y > length / 2.0 && abs(edge.midpoint.z) < 1e-9 && stood.facesOn(edge).any { it.name.value.startsWith("rib") }
        }
        assertEquals(2, feet.size, "a foot either side")
        return Blends.fillet(stood, feet, 1.0, "feet").orThrow()
    }

    @Test
    fun aRibWithRoomForItsFeetThickensWithItsRound() {
        val made = resized(onAPad(2.5), 2.5, 2.7)
        assertNear(checkedProperties(onAPad(2.7)).volume, checkedProperties(made).volume, what = "the volume:")
    }

    @Test
    fun aRibWhoseWallsCannotFollowItsRoundIsRefusedNotMadeLower() {
        val body = onAPad(2.5)
        val round = body.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - 2.5) < 1e-9 } == true }
        val refused = Rounds.resize(body, setOf(round.name), 3.5)
        assertTrue(refused is Outcome.Failed, "refused: its feet have no room on the pad")
        assertTrue("cannot follow it" in refused.failure.message, refused.failure.message)
    }

    /** A plate of [half] each side of z 0, 20 by 15 past its corner at x and y 0, its two edges there round, a ball where they meet. */
    private fun cornered(half: Double): Body {
        val plate = box(20.0, 15.0, 2.0 * half, Vec3(0.0, 0.0, -half), "plate")
        val low = Solids.cylinder(half, 20.0, "low", Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)).orThrow()
        val left = Solids.cylinder(half, 15.0, "left", Frame(Vec3.ZERO, Vec3.Z, Vec3.X)).orThrow()
        val quarter = Profile(
            ProfileLoop.Path(
                Vec2(0.0, -half),
                listOf(Segment.ArcTo(Vec2(0.0, half), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -half))),
            ),
        )
        val ball = Solids.revolve(quarter, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2.0 * PI, "ball").orThrow()
        return listOf(low, left, ball).fold(plate) { made, tool -> Booleans.union(made, tool).orThrow() }
    }

    @Test
    fun theBallBetweenTwoFullRoundsMovesWithThem() {
        val body = cornered(2.5)
        val round = body.faces.first { it.surface is Cylinder }
        assertTrue(FullRounds.isFull(body, round.name), "a full round")
        val made = Rounds.resize(body, setOf(round.name), 2.0).orThrow()
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        assertNear(checkedProperties(cornered(2.0)).volume, checkedProperties(made).volume, what = "the volume:")
    }

    /** A pocket 1 deep and twice [half] wide in a plate whose edge at x 40 is rounded at 4: its end about x 36 less [from]. */
    private fun pocketed(half: Double, from: Double): Body {
        val plate = box(40.0, 30.0, 10.0, Vec3(0.0, -15.0, -10.0), "plate")
        val edge = plate.edges.single { it.midpoint.distanceTo(Vec3(40.0, 0.0, 0.0)) < 1e-9 }
        val rounded = Blends.fillet(plate, listOf(edge), 4.0, "round").orThrow()
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(10.0, -half),
                listOf(
                    Segment.LineTo(Vec2(36.0 - from, -half)),
                    Segment.ArcTo(Vec2(36.0 - from, half), Vec2(36.0 - from, 0.0), true),
                    Segment.LineTo(Vec2(10.0, half)),
                    Segment.ArcTo(Vec2(10.0, -half), Vec2(10.0, 0.0), true),
                ),
            ),
        )
        val slot = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), 2.0, "slot").orThrow()
        return Booleans.subtract(rounded, slot).orThrow()
    }

    @Test
    fun aSlotThatTouchesARoundInAPointComesAwayFromItMadeNarrower() {
        val body = pocketed(3.0, 3.0)
        val round = body.faces.first { (it.surface as? Cylinder)?.radius == 3.0 }
        assertTrue(FullRounds.isFull(body, round.name), "a full round")
        val touched = body.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().filter {
            it.position.distanceTo(Vec3(36.0, 0.0, 0.0)) <
                1e-6
        }
        assertEquals(4, body.edges.count { it.startVertex in touched || it.endVertex in touched }, "the two borders meet in one corner")
        val made = Rounds.resize(body, setOf(round.name), 2.0).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        assertNear(checkedProperties(pocketed(2.0, 3.0)).volume, checkedProperties(made).volume, what = "the volume:")
    }

    /**
     * An arm [half] each side of y 0 out along x from a boss of 20 round y, its end a half circle about x 40, with
     * fillets of 1 along its top rim, and one of 1 inside where it springs from the boss on one side, which goes round
     * the rim's fillet there and along the top to a hole drilled down where the two meet.
     */
    private fun arm(half: Double): Body {
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(5.0, -half),
                listOf(
                    Segment.LineTo(Vec2(40.0, -half)),
                    Segment.ArcTo(Vec2(40.0, half), Vec2(40.0, 0.0), true),
                    Segment.LineTo(Vec2(5.0, half)),
                    Segment.LineTo(Vec2(5.0, -half)),
                ),
            ),
        )
        val arm = Solids.extrude(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 8.0, "arm").orThrow()
        val boss = Solids.cylinder(20.0, 40.0, "boss", Frame(Vec3(0.0, -20.0, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val bare = Booleans.union(boss, arm).orThrow()
        val rim = bare.edges.filter { it.midpoint.x > 21.0 && abs(it.midpoint.z - 8.0) < 1e-9 }
        val drill = Solids.cylinder(1.5, 30.0, "drill", Frame(Vec3(18.0, 0.0, 4.0), Vec3.X, Vec3.Y)).orThrow()
        val eased = Booleans.subtract(Blends.fillet(bare, rim, 1.0, "rim").orThrow(), drill).orThrow()
        val root = eased.edges.filter { edge ->
            val at = edge.midpoint
            val out = kotlin.math.hypot(at.x, at.z)
            abs(out - 20.0) < 1e-6 && at.x > 0.0 && at.z > 1e-6 && at.z < 9.0 && at.y > 0.0 && at.y < half + 1.0
        }
        return Blends.fillet(eased, root, 1.0, "root").orThrow()
    }

    @Test
    fun anArmsRoundEndTakesItsRimsFilletsAndTheOneRoundThemAlong() {
        for (to in listOf(6.0, 4.0)) {
            val made = resized(arm(5.0), 5.0, to)
            assertNear(checkedProperties(arm(to)).volume, checkedProperties(made).volume, what = "the volume of an arm made $to each side:")
        }
    }
}
