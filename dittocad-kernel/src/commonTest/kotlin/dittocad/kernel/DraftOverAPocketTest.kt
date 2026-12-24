package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/** A flat face with a pocket in it, drafted so far down through the body that the pocket lies wholly over the drafted plane. */
class DraftOverAPocketTest {
    private fun box(low: Vec3, size: Vec3, name: String) = Solids.box(size, name, Frame(low, Vec3.X, Vec3.Y)).orThrow()

    /** The pull leans half a right angle from the face, about its edge at x = [LONG]. */
    @Test
    fun aPocketsFloorGoesWithTheRestOfWhatTheDraftTakes() {
        val plate = box(Vec3.ZERO, Vec3(LONG, WIDE, HIGH), "plate")
        val pocket = box(Vec3(1.0, 1.0, FLOOR), Vec3(DEEP, WIDE - 2.0, HIGH), "pocket")
        val body = Booleans.subtract(plate, pocket).orThrow()
        val neutral = Frame.fromZ(Vec3(LONG, 0.0, HIGH), Vec3(1.0, 0.0, 1.0).normalized())
        val made = Shells.draft(body, setOf(FaceName("plate.top")), ANGLE, neutral).orThrow()
        assertEquals(1, made.shells.size)
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message })
        val run = HIGH / tan(PI / 4 - ANGLE)
        assertEquals(WIDE * HIGH * run / 2, MassProperties.of(made).volume, 1e-6)
    }

    /** Pulled about a line near the rim, the disc is cut on one side of it and filled on the other, a sliver of the face. */
    @Test
    fun aDiscCutBelowItsPocketIsThePlainDiscCutSo() {
        val disc = Solids.cylinder(RADIUS, HIGH, "disc").orThrow()
        val pocket = box(Vec3(-2.0, -HIGH, 2.0), Vec3(4.0, 3.0, HIGH), "pocket")
        val neutral = Frame.fromZ(Vec3(0.0, RADIUS - 1.0, HIGH), Vec3(0.0, sqrt(3.0), 1.0).normalized())
        val (plain, pocketed) = listOf(disc, Booleans.subtract(disc, pocket).orThrow()).map { body ->
            Shells.draft(body, setOf(FaceName("disc.top")), ANGLE, neutral).orThrow()
        }
        assertEquals(plain.faces.size, pocketed.faces.size)
        assertEquals(MassProperties.of(plain).volume, MassProperties.of(pocketed).volume, 1e-6)
    }

    private companion object {
        const val RADIUS = 10.0
        const val LONG = 30.0
        const val WIDE = 10.0
        const val HIGH = 6.0
        const val FLOOR = 1.0
        const val DEEP = 8.0
        const val ANGLE = PI / 60
    }
}
