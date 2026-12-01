package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A pin standing out of a disk's rim, as a drive dog's (KB-34), its foot's corners just where the disk's rounded edges
 * run smoothly into the rim, and the rounds written as two faces each, one under the pin and one round the rest, as a
 * file wrote Wabeco's. Its wall pushed in, each corner splits: one stays where the two pieces of the round meet the rim,
 * and one goes where the thinner wall crosses the line along which the round's piece under the pin runs into the rim, a
 * piece that met the rim nowhere before. Steps towards where the wall, the rim and that piece meet slid up the rim, which
 * the round touches there, and the move was refused ("the offsets of the faces round a corner do not meet at one point").
 */
class PinPushedIntoRoundTest {
    /** The disk turned [angle] about z from [from]. */
    private fun disk(from: Double, angle: Double, name: String): Body {
        val (bottom, top) = -THICK / 2.0 to THICK / 2.0
        val section = ProfileLoop.Path(
            Vec2(bottom, 0.0),
            listOf(
                Segment.LineTo(Vec2(bottom, RIM - ROUND)),
                Segment.ArcTo(Vec2(bottom + ROUND, RIM), Vec2(bottom + ROUND, RIM - ROUND), counterclockwise = false),
                Segment.LineTo(Vec2(top - ROUND, RIM)),
                Segment.ArcTo(Vec2(top, RIM - ROUND), Vec2(top - ROUND, RIM - ROUND), counterclockwise = false),
                Segment.LineTo(Vec2(top, 0.0)),
                Segment.LineTo(Vec2(bottom, 0.0)),
            ),
        )
        val frame = Frame(Vec3.ZERO, Vec3.Z, Vec3(cos(from), sin(from), 0.0))
        return Solids.revolve(Profile(section), frame, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), angle, name).orThrow()
    }

    private fun pin(radius: Double): Body =
        Solids.cylinder(radius, LONG - RIM / 2.0, "pin", Frame(Vec3(RIM / 2.0, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()

    /** The disk with its rounds in two faces each, the pieces under the pin between the meridians through its foot's corners. */
    private fun pinned(): Body {
        val across = sqrt(PIN * PIN - FLAT * FLAT)
        val half = atan2(across, sqrt(RIM * RIM - across * across))
        val under = disk(-half, 2.0 * half, "under")
        val rest = disk(half, 2.0 * PI - 2.0 * half, "rest")
        val apart = (under.faces + rest.faces).filter { it.surface is Torus }.map { it.name }.toSet()
        val split = Booleans.apply(BooleanKind.UNION, under, rest, Tolerance.DEFAULT, apart).orThrow()
        return Booleans.apply(BooleanKind.UNION, split, pin(PIN), Tolerance.DEFAULT, apart).orThrow()
    }

    @Test
    fun aPinPushedInWhereTheDisksRoundsRunIntoItsRimLeavesTheRimAndRoundsWhole() {
        val body = pinned()
        assertTrue(body.faces.count { it.surface is Torus } == 4, "the rounds lie in two faces each: ${body.faces.map { it.name.value }}")
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius == PIN }.name
        listOf(0.005, 0.05, 0.3).forEach { by ->
            val expected = Booleans.union(disk(0.0, 2.0 * PI, "disk"), pin(PIN - by)).orThrow()
            val moved = Shells.moveFace(body, wall, -by).orThrow()
            assertNear(MassProperties.of(expected).volume, checkedProperties(moved).volume, 1e-7, "pushed in $by:")
        }
    }

    /**
     * Pushed in past the height the rounds run into the rim at, the pin's foot comes clear of both rounds: their edges
     * with the pin close up, each round's edge with the rim runs on whole across where the pin stood, and the pin
     * stands on the rim alone.
     */
    @Test
    fun aPinPushedInClearOfTheDisksRoundsStandsOnItsRimAlone() {
        val body = Booleans.union(disk(0.0, 2.0 * PI, "disk"), pin(PIN)).orThrow()
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius == PIN }.name
        listOf(0.6, 1.0).forEach { by ->
            val expected = Booleans.union(disk(0.0, 2.0 * PI, "disk"), pin(PIN - by)).orThrow()
            val moved = Shells.moveFace(body, wall, -by).orThrow()
            assertNear(MassProperties.of(expected).volume, checkedProperties(moved).volume, 1e-7, "pushed in $by:")
        }
    }

    private companion object {
        const val RIM = 24.0
        const val THICK = 15.0
        const val ROUND = 0.6
        const val PIN = 7.45
        const val LONG = 40.0

        /** How high the rounds run into the rim. */
        const val FLAT = THICK / 2.0 - ROUND
    }
}
