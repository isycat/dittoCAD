package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block with a round hole through it that two flats slanting in from either side narrow to a slot at the top. The
 * hole's wall, drafted about one flat, leaves the hole for a channel that rises square to that flat: it ends where it
 * meets the other flat, and the hole beside and below it is filled in.
 */
class DraftHollowTest {
    private val up = sqrt(1 - ALONG * ALONG)

    private fun holed(): Body {
        val square = Profile.rectangle(WIDE, WIDE, Vec2(-WIDE / 2, -WIDE / 2))
        val block = Solids.extrude(square, level(BOTTOM), TOP - BOTTOM, "block").orThrow()
        val round = Solids.extrude(Profile.circle(RADIUS), level(BOTTOM), TOP - BOTTOM, "hole").orThrow()
        fun half(z: Double) = RADIUS - (z - MEETS) * ALONG / up
        val (low, high) = BOTTOM - 1 to TOP + 1
        val slot = Profile.polygon(listOf(Vec2(-half(low), low), Vec2(half(low), low), Vec2(half(high), high), Vec2(-half(high), high)))
        val between = Solids.extrude(slot, Frame(Vec3(-WIDE / 2, 0.0, 0.0), Vec3.Y, Vec3.Z), WIDE, "slot").orThrow()
        return Booleans.subtract(block, Booleans.intersect(round, between).orThrow()).orThrow()
    }

    private fun level(z: Double) = Frame(Vec3(0.0, 0.0, z), Vec3.X, Vec3.Y)

    @Test
    fun theHoleBecomesAChannelSquareToTheFlat() {
        val block = holed()
        val wall = block.faces.single { it.surface is Cylinder }.name
        val flat = Frame.fromZ(Vec3(0.0, -RADIUS, MEETS), Vec3(0.0, up, -ALONG))
        val made = Shells.draft(block, setOf(wall), PI / 60, flat).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(block), Tolerance.DEFAULT).map { it.message })
        assertEquals(1, made.facesCalled(wall).size)
        assertEquals(FILLED, MassProperties.of(made).volume - MassProperties.of(block).volume, SUMMED)
    }

    private companion object {
        const val WIDE = 40.0
        const val RADIUS = 5.0
        const val TOP = 15.0
        const val BOTTOM = -10.0

        /** How high the flats leave the hole's wall. */
        const val MEETS = 5.0

        /** How far the pull, square to a flat, leans along the hole. */
        const val ALONG = 0.36

        /** The hole's volume less the channel's, summed over 4000 by 4000 lines across the channel, and how near that sum comes. */
        const val FILLED = 1126.386
        const val SUMMED = 0.01
    }
}
