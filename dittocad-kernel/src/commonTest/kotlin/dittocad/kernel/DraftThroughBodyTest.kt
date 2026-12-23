package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftBoolean
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A flat face drafted alone far past its own outline, or beside a round it ran smoothly into. */
class DraftThroughBodyTest {
    private val slope = tan(ANGLE)

    /** A narrow chamfer turned steep runs on down the side until its plane comes out, and stops where it ran smoothly round a corner. */
    @Test
    fun aNarrowChamferTurnedSteepIsCutThroughToWhereItsPlaneComesOut() {
        val block = Solids.box(Vec3(SIZE, SIZE, SIZE), "block").orThrow()
        val upright = block.edges.single { it.midpoint.distanceTo(Vec3(SIZE, SIZE, SIZE / 2)) < 1e-9 }
        val rounded = Blends.fillet(block, listOf(upright), CORNER, "corner").orThrow()
        val straight = Vec3(SIZE, (SIZE - CORNER) / 2, SIZE)
        val rim = rounded.edges.filter { (it.curve is Circle && it.midpoint.z > SIZE - 1e-9) || it.midpoint.distanceTo(straight) < 1e-9 }
        val body = Blends.chamfer(rounded, rim, WIDTH, "chamfer").orThrow()
        val chamfer = body.faces.single { face ->
            (face.surface as? Plane)?.frame?.z?.let { abs(it.x) > SLANTED && abs(it.z) > SLANTED } == true
        }
        val neutral = Frame(Vec3(0.0, 0.0, SIZE), Vec3.X, Vec3.Y)
        // Between the plane and the side, down to where they meet, less what the chamfer had taken off.
        val taken = (SIZE - CORNER) * (WIDTH * WIDTH / slope - WIDTH * WIDTH) / 2
        val cut = assertNotNull(DraftBoolean.draftedOrNull(body, chamfer.name, ANGLE, neutral, Tolerance.DEFAULT))
        for (drafted in listOf(cut, Shells.draft(body, setOf(chamfer.name), ANGLE, neutral).orThrow())) {
            assertNear(taken, checkedProperties(body).volume - checkedProperties(drafted).volume, 1e-6, "the wedge cut away:")
            assertEquals(body.faces.size + 1, drafted.faces.size, "a wall added beside the round corner, and no other face")
            assertTrue(drafted.faces.map { it.name }.containsAll(body.faces.map { it.name }), "each face called as before")
        }
    }

    /** A step half round a channel, rounded over into the narrower half, drafted from the flat top the channel is cut in. */
    @Test
    fun aStepTiltedAwayFromItsRoundKeepsToItsOwnSideOfTheChannel() {
        val block = Solids.box(Vec3(40.0, 30.0, 15.0), "block", Frame(Vec3(-20.0, -15.0, -15.0), Vec3.X, Vec3.Y)).orThrow()
        val sharp = listOf(Triple(-25.0, NARROW, "narrow"), Triple(0.0, WIDE, "wide")).fold(block) { left, (from, radius, name) ->
            Booleans.subtract(left, Solids.cylinder(radius, 50.0, name, Frame(Vec3(from, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()).orThrow()
        }
        val lip = sharp.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, -NARROW)) < 1e-6 }
        val body: Body = Blends.fillet(sharp, listOf(lip), 0.3, "round").orThrow()
        val step = body.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.x) < 1e-9 } }
        val drafted = Shells.draft(body, setOf(step.name), ANGLE, Frame.WORLD).orThrow()
        // What the tilted step gains over the half ring between the two radii, the round over its lip laid back.
        val gained = slope * 2.0 / 3.0 * (WIDE * WIDE * WIDE - NARROW * NARROW * NARROW)
        val volume = checkedProperties(drafted).volume - checkedProperties(body).volume
        assertTrue(abs(volume - gained) < 0.02 * gained, "gained $volume, not $gained")
        assertEquals(body.faces.size, drafted.faces.size)
    }

    /** One flank of a ridge standing out of a round bar, tilted out from the other, is filled in under until it meets the bar again. */
    @Test
    fun aRidgesFlankTiltedOutIsFilledInDownToTheBarItStandsOn() {
        val bar = Solids.cylinder(BAR, HIGH, "bar").orThrow()
        val sloping = { side: Double -> Vec2(-cos(HALF) * 2, side * sin(HALF) * 2) }
        val tip = Vec2(TIP, 0.0)
        val outline = Profile.polygon(listOf(tip, tip + sloping(1.0), tip + sloping(-1.0)))
        val ridge = Solids.extrude(outline, Frame.WORLD, HIGH, "ridge").orThrow()
        val body = Booleans.union(bar, ridge).orThrow()
        val outward = { side: Double -> Vec3(sin(HALF), side * cos(HALF), 0.0) }
        val flank = body.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).distanceTo(outward(1.0)) < 1e-9 }
        val neutral = Frame.fromZ(Vec3(TIP, 0.0, 0.0), outward(-1.0))
        val drafted = assertNotNull(DraftBoolean.draftedOrNull(body, flank.name, ANGLE, neutral, Tolerance.DEFAULT))
        // From the tip down a line that far from the bar's middle, to where it meets the bar.
        val down = { lean: Double -> TIP * cos(lean) - sqrt(BAR * BAR - TIP * TIP * sin(lean) * sin(lean)) }
        // The two flanks stood 2 HALF apart; the one tilted now stands square to the other, and the draft's angle more.
        val lean = PI / 2 + ANGLE - HALF
        val (before, after) = down(HALF) to down(lean)
        val chord = sqrt(before * before + after * after - 2 * before * after * cos(lean - HALF))
        val turn = 2 * asin(chord / (2 * BAR))
        val added = HIGH * (before * after * sin(lean - HALF) / 2 - BAR * BAR * (turn - sin(turn)) / 2)
        assertNear(added, checkedProperties(drafted).volume - checkedProperties(body).volume, 1e-6, "filled in under the flank:")
        assertEquals(body.faces.map { it.name }.toSet(), drafted.faces.map { it.name }.toSet(), "no wall left over the bar")
    }

    private companion object {
        const val ANGLE = 3 * PI / 180
        const val SIZE = 20.0
        const val WIDTH = 0.5
        const val CORNER = 3.0
        const val SLANTED = 0.1
        const val NARROW = 7.0
        const val WIDE = 8.0
        const val BAR = 3.0
        const val TIP = 3.4
        const val HIGH = 5.0
        const val HALF = PI / 5
    }
}
