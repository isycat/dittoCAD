package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Two fillets of one radius that meet at a corner of three planes, below a sloping top: one of their edges runs on at its other
 * end into the solid, smoothly into a curve that turns away.
 */
class FilletsCrossAtACornerTest {
    @Test
    fun bothMadeTogetherAreTheOneMadeAfterTheOther() {
        val rim = listOf(
            Segment.LineTo(Vec2(LONG, 0.0)),
            Segment.ArcTo(Vec2(LONG + ROUND, -ROUND), Vec2(LONG, -ROUND), counterclockwise = false),
            Segment.LineTo(Vec2(2 * LONG, -ROUND)),
            Segment.LineTo(Vec2(2 * LONG, WIDE)),
            Segment.LineTo(Vec2(0.0, WIDE)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        val block = Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, 0.0), rim)), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 2 * LONG, "block")
        val up = Vec3(cos(SLOPE), 0.0, sin(SLOPE))
        val above = Solids.box(Vec3(4 * LONG, 4 * LONG, 4 * LONG), "above", Frame(HIGH - (up + Vec3.Y) * LONG, up, Vec3.Y))
        val body = Booleans.subtract(block.orThrow(), above.orThrow()).orThrow()
        val runningOn = HIGH + Vec3(1.0, 0.0, tan(SLOPE)) * (LONG / 2)
        val across = HIGH + Vec3.Y * (WIDE / 2)
        val inTurn = body.rounded(runningOn).rounded(across)
        val together = body.rounded(runningOn, across)
        assertEquals(emptyList(), BodyCheck.findings(together).map { it.message })
        assertEquals(emptyList(), together.creasesSince(body))
        assertEquals(MassProperties.of(inTurn).volume, MassProperties.of(together).volume, NEAR)
    }

    /** This body with the edges nearest [at] filleted. */
    private fun Body.rounded(vararg at: Vec3): Body =
        Blends.filletMade(this, at.map { near -> edges.minBy { it.distanceTo(near) } }, 1.0, "fillet at ${at.size} ${at.first()}").orThrow()

    private companion object {
        const val LONG = 10.0
        const val WIDE = 6.0
        const val ROUND = 3.0
        const val SLOPE = 0.3
        const val NEAR = 1e-6

        /** Where the sloping top meets the corner. */
        val HIGH = Vec3(0.0, 0.0, 8.0)
    }
}
