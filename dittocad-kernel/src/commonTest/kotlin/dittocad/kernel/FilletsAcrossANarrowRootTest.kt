package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HALF = 10.0
private const val DEPTH = 2.0
private const val LAND = 0.25
private const val FLANK = 20.0 * PI / 180

/**
 * A groove like a rack's tooth space (Wabeco Bras 350's rack, its fillets made 1.4 times larger): two flanks 20 degrees
 * off upright and a flat root 0.5 wide between them, both root edges filleted. Where the two fillets' contacts on the root
 * would pass each other, the root is left nothing of: the ball rests on both flanks, as one round of the root, above the
 * flat, and the two fillets are that one round.
 */
class FilletsAcrossANarrowRootTest {
    /** Where the flank on the side [side] (-1 or 1) stands on the root, and the way it runs up from there. */
    private fun foot(side: Double) = Vec2(side * LAND, -DEPTH)

    private fun upFlank(side: Double) = Vec2(side * sin(FLANK), cos(FLANK))

    /** A solid along x, from x = -10 to 10, of [loop] in the y-z plane. */
    private fun alongX(loop: ProfileLoop.Path, name: String): Body =
        Solids.extrude(Profile(loop), Frame(Vec3(-HALF, 0.0, 0.0), Vec3.Y, Vec3.Z), 2 * HALF, name).orThrow()

    /** A block 20 by 20 by 10 down from z = 0, the groove cut along x down its top. */
    private fun grooved(): Body {
        val block = box(2 * HALF, 2 * HALF, HALF, Vec3(-HALF, -HALF, -HALF), "block")
        val reach = (DEPTH + 1.0) / cos(FLANK)
        val groove = ProfileLoop.Path(
            foot(-1.0),
            listOf(foot(1.0), foot(1.0) + upFlank(1.0) * reach, foot(-1.0) + upFlank(-1.0) * reach, foot(-1.0)).map(Segment::LineTo),
        )
        return Booleans.subtract(block, alongX(groove, "groove")).orThrow()
    }

    /** What a round of [radius] resting on both flanks fills of the groove: from the root up to the ball. */
    private fun filled(radius: Double): ProfileLoop.Path {
        // The centre on z's axis is a radius from each flank's line: (centre - foot) x up = radius on the near side.
        val centre = Vec2(0.0, -DEPTH + (radius - LAND * cos(FLANK)) / sin(FLANK))
        val touching = { side: Double ->
            foot(side) +
                upFlank(side) * ((centre - foot(side)).let { it.x * upFlank(side).x + it.y * upFlank(side).y })
        }
        return ProfileLoop.Path(
            touching(-1.0),
            listOf(
                Segment.LineTo(foot(-1.0)),
                Segment.LineTo(foot(1.0)),
                Segment.LineTo(touching(1.0)),
                Segment.ArcTo(touching(-1.0), centre, false),
            ),
        )
    }

    @Test
    fun theFilletsBecomeOneRoundOfTheRoot() {
        val groove = grooved()
        val edges = groove.edges.filter { it.curve is Line && abs(it.midpoint.z + DEPTH) < 1e-9 && abs(abs(it.midpoint.y) - LAND) < 1e-9 }
        assertEquals(2, edges.size, "the root's two edges")
        listOf(0.665, 1.0).forEach { radius ->
            val filleted = Blends.fillet(groove, edges, radius, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted), "a sound solid at $radius")
            assertNear(
                groove.properties.volume + alongX(filled(radius), "fill").properties.volume,
                filleted.properties.volume,
                1e-9,
                "volume at $radius:",
            )
        }
    }
}
