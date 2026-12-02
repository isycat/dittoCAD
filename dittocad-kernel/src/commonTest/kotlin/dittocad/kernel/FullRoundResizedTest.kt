package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FullRounds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over
import kotlin.math.PI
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
        val round = body.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> kotlin.math.abs(r - from) < 1e-9 } == true }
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
}
