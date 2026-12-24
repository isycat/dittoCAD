package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FullRounds
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WidenedRound
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A rib that touches a round shaft along a line and runs out to nothing where the shaft ends. Its full round made larger,
 * the whole rib comes out thicker and longer, also where a pipe through its wall parts that wall.
 */
class WidenedRoundTest {
    private val slope = 0.267

    /** The rib alone, a round of [radius] along its top: its axis is where the crown of a round of 0.5 ends in the tip. */
    private fun rib(radius: Double): Body {
        val along = Vec3(cos(slope), sin(slope), 0.0)
        val out = Vec3(sin(slope), -cos(slope), 0.0)
        val section = Profile(
            ProfileLoop.Path(
                Vec2(-6.0, -radius),
                listOf(
                    Segment.LineTo(Vec2(0.0, -radius)),
                    Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true),
                    Segment.LineTo(Vec2(-6.0, radius)),
                    Segment.LineTo(Vec2(-6.0, -radius)),
                ),
            ),
        )
        val foot = Vec3(18.0, -4.5, 0.0) - out * 0.5 - along * 15.0
        val bar = Solids.extrude(section, Frame(foot, out, along cross out), 30.0, "rib").orThrow()
        return Booleans.intersect(bar, box(30.0, 20.0, 20.0, Vec3(11.0, -24.5, -10.0), "room")).orThrow()
    }

    /** A block with a round shaft on it, the [rib] of [radius] in the angle between them, and [more]. */
    private fun part(radius: Double, more: List<Body> = emptyList()): Body {
        val shaft = Solids.cylinder(4.5, 8.0, "shaft", Frame(Vec3(10.0, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()
        val block = box(11.0, 24.0, 24.0, Vec3(0.0, -12.0, -12.0), "block")
        return (listOf(shaft) + more + rib(radius)).fold(block) { made, next -> Booleans.union(made, next).orThrow() }
    }

    /** A block with the [part] of [radius] taken out of it: the rib is a slot there. */
    private fun mould(radius: Double): Body {
        val block = box(50.0, 40.0, 40.0, Vec3(-5.0, -20.0, -20.0), "mould")
        return Booleans.subtract(block, part(radius)).orThrow()
    }

    private fun roundOf(body: Body): Face =
        body.faces.single { (it.surface as? Cylinder)?.radius?.let { r -> abs(r - 0.5) < 1e-9 } == true }

    /** [made] of [body] by the round [of] at [to]: sound, a full round still, and every face named as it was. */
    private fun checked(made: Body, body: Body, of: Face, to: Double): Double {
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertNear(to, (made.faces.single { it.name == of.name }.surface as Cylinder).radius, what = "the radius:")
        assertTrue(FullRounds.isFull(made, of.name), "a full round still")
        return checkedProperties(made).volume
    }

    @Test
    fun aRibLaidAnewIsTheRibOfThatThickness() {
        val body = part(0.5)
        for (to in listOf(0.6, 0.75)) {
            val made = assertNotNull(WidenedRound.of(body, roundOf(body), Tolerance.DEFAULT)?.made(to), "made at $to")
            assertNear(checkedProperties(part(to)).volume, checked(made, body, roundOf(body), to), what = "the volume at $to:")
            assertEquals(body.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet(), "every face named as it was")
        }
    }

    @Test
    fun aSlotLaidAnewIsTheSlotOfThatWidth() {
        val body = mould(0.5)
        val made = assertNotNull(WidenedRound.of(body, roundOf(body), Tolerance.DEFAULT)?.made(0.75), "made")
        assertNear(checkedProperties(mould(0.75)).volume, checked(made, body, roundOf(body), 0.75), what = "the volume:")
    }

    @Test
    fun aRibIsNotLaidAnewThinner() {
        val body = part(0.5)
        assertNull(WidenedRound.of(body, roundOf(body), Tolerance.DEFAULT)?.made(0.4), "the wider rib is no longer covered")
    }

    /** The volumes of a rib of 0.75 with a pipe of [radius] through its wall: built so, and made so from one of 0.5. */
    private fun piped(radius: Double, middle: Vec3, pieces: Int): Pair<Double, Double> {
        val way = Vec3(0.0, 0.728, -0.685).normalized()
        val pipe = Solids.cylinder(radius, 10.0, "pipe", Frame.fromZ(middle - way * 4.0, way)).orThrow()
        val body = part(0.5, listOf(pipe))
        val made = Rounds.resize(body, setOf(roundOf(body).name), 0.75).orThrow()
        assertEquals(1, body.faces.count { it.name.value.startsWith("rib.side0") }, "one wall there before")
        assertEquals(pieces, made.faces.count { it.name.value.startsWith("rib.side0") }, "pieces of it after")
        return checkedProperties(part(0.75, listOf(pipe))).volume to checked(made, body, roundOf(body), 0.75)
    }

    @Test
    fun aRibWhoseWallAPipePartsIsAFullRoundStill() {
        val (built, made) = piped(2.0, Vec3(14.0, -5.24, 3.476), pieces = 2)
        assertNear(built, made, what = "the volume:")
    }

    /** Moved by its faces, the wall's line under the round would cross the pipe's rim and end on it further on. */
    @Test
    fun aRibWhoseWallEndsInAPipeIsNotMadeWithItsOutlineCrossingItself() {
        val (built, made) = piped(3.0, Vec3(14.65, -3.59, 3.476), pieces = 1)
        assertNear(built, made, what = "the volume:")
    }
}
