package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A chamfer of one edge of a smooth run, the edges it runs on into not picked: where nothing narrows it to a point past
 * its ends, it keeps its width all along the edge and ends in flat faces square to it.
 */
class ChamferEndingFlatInARunTest {
    /** A plate with a dip in its side, flat [HALF] either side of the middle and rising in rounds, its rim there chamfered by [bevel]. */
    private fun plate(bevel: Double): Body {
        val outline = ProfileLoop.Path(
            Vec2(-WIDE, -DEEP),
            listOf(
                Segment.LineTo(Vec2(WIDE, -DEEP)),
                Segment.LineTo(Vec2(WIDE, ROUND)),
                Segment.LineTo(Vec2(HALF + ROUND, ROUND)),
                Segment.ArcTo(Vec2(HALF, 0.0), Vec2(HALF, ROUND), false),
                Segment.LineTo(Vec2(-HALF, 0.0)),
                Segment.ArcTo(Vec2(-HALF - ROUND, ROUND), Vec2(-HALF, ROUND), false),
                Segment.LineTo(Vec2(-WIDE, ROUND)),
                Segment.LineTo(Vec2(-WIDE, -DEEP)),
            ),
        )
        val plate = Solids.extrude(Profile(outline), Frame.WORLD, THICK, "plate").orThrow()
        val rim = plate.edges.filter { edge ->
            val at = edge.midpoint
            at.z > THICK - NEAR && at.y > -NEAR && at.y < ROUND - NEAR && abs(at.x) < WIDE - NEAR
        }
        return Blends.chamfer(plate, rim, bevel, "rim").orThrow()
    }

    /** The straight edge at the foot of [body]'s bevel, in its dip. */
    private fun foot(body: Body, bevel: Double): Edge = body.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, THICK - bevel)) < NEAR }

    @Test
    fun aStraightPieceOfABevelledRimKeepsItsWidthToItsEnds() {
        val body = plate(BEVEL)
        val made = Blends.chamfer(body, listOf(foot(body, BEVEL)), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val gone = Booleans.subtract(body, made).orThrow()
        assertTrue(gone.vertices.all { it.position.x in -HALF - NEAR..HALF + NEAR }, "nothing goes beside the rounds")
        val section = SIZE * SIZE * sin(PI / 4) / 2
        assertEquals(section * 2 * HALF, MassProperties.of(body).volume - MassProperties.of(made).volume, NEAR)
    }

    @Test
    fun aBevelNarrowerThanTheChamferIsRefused() {
        val body = plate(NARROW)
        assertIs<Outcome.Failed>(Blends.chamfer(body, listOf(foot(body, NARROW)), SIZE, "bevel"))
    }

    private companion object {
        const val HALF = 4.0
        const val ROUND = 3.0
        const val WIDE = 9.0
        const val DEEP = 5.0
        const val THICK = 5.0
        const val BEVEL = 1.0
        const val NARROW = 0.2
        const val SIZE = 0.5
        const val NEAR = 1e-6
    }
}
