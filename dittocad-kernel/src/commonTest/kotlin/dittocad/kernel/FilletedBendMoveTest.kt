package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A strip that steps up from a low flat to a high one through two bends, its long top edges rounded: the low flat moved. */
class FilletedBendMoveTest {
    private val inner = 2.0
    private val outer = 3.0
    private val width = 6.0
    private val round = 0.2
    private val high = inner + outer
    private val centre = 11.0

    /** The strip with its low flat [raised], the inner bend rolled between it and the outer bend where the two then touch. */
    private fun strip(raised: Double): Body {
        val rolled = Vec2(centre - sqrt(high * high - raised * raised), raised + inner)
        val top = Vec2(centre, inner)
        val meeting = top + (rolled - top) * (outer / high)
        val outline = ProfileLoop.Path(
            Vec2(0.0, -4.0),
            listOf(
                Segment.LineTo(Vec2(20.0, -4.0)),
                Segment.LineTo(Vec2(20.0, high)),
                Segment.LineTo(Vec2(centre, high)),
                Segment.ArcTo(meeting, top, counterclockwise = true),
                Segment.ArcTo(Vec2(rolled.x, raised), rolled, counterclockwise = false),
                Segment.LineTo(Vec2(0.0, raised)),
                Segment.LineTo(Vec2(0.0, -4.0)),
            ),
        )
        val plain = Solids.extrude(Profile(outline), Frame.WORLD, width, "strip").orThrow()
        val along = { edge: Edge ->
            val at = edge.midpoint
            at.y > -1.0 && at.x > 1e-6 && at.x < 20.0 - 1e-6 && (at.z < 1e-6 || at.z > width - 1e-6)
        }
        return Blends.fillet(plain, plain.edges.filter(along), round, "side").orThrow()
    }

    /** The straight rounds go up whole and the bends' are rolled anew: each pair still parts where the new bend begins. */
    @Test
    fun theRoundsOfTheFlatAndOfItsBendFollowItAsFarAsItGoes() {
        val still = strip(0.0)
        val low = still.faces.single { face -> face.surface is Plane && face.edges.all { abs(it.midpoint.y) < 1e-6 } }
        for (raised in listOf(0.3, 0.5, 1.0, -0.5)) {
            val moved = Shells.shiftFace(still, low.name, Vec3.Y * raised).orThrow()
            assertTrue(BodyCheck.findings(moved).isEmpty(), "raised $raised")
            assertEquals(still.faces.size, moved.faces.size, "raised $raised leaves no step")
            assertEquals(MassProperties.of(strip(raised)).volume, MassProperties.of(moved).volume, 1e-6, "raised $raised")
        }
    }
}
