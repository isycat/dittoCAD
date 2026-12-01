package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The wall's radius, the ball's, and how far the ball pokes out through the wall. */
private const val WALL = 5.0
private const val BALL = 2.0
private const val POKE = 3e-5

/** How far off the origin the two are moved: a metre. */
private const val FAR = 1000.0

/** How near the sliver's volume moved that far comes to its volume at the origin, as a share of it. */
private const val SAME = 2e-8

/**
 * A ball poking 30 µm out through a round wall, the cap outside it cut off: a sliver a few microns thick, whose faces
 * cross at a few thousandths of a radian. Its volume is what its faces' sums of p / 3 cancel to, each its distance from
 * the origin times its area: summed about the origin, 1 m off, it came out five parts in a million from its volume at
 * the origin, and a filter's pleats cut thinner still against their housing, 130 mm off, came out as much as twenty
 * times their volume either way, and the check of the cut refused it for enclosing less than nothing.
 */
class SliverFarFromTheOriginTest {
    private fun ball(): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -BALL),
                listOf(Segment.ArcTo(Vec2(0.0, BALL), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -BALL))),
            ),
        ),
        Frame(Vec3(WALL - BALL + POKE, 0.0, 0.0), Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        2 * PI,
        "ball",
    ).orThrow()

    private fun capped(at: Vec3): Double {
        val wall = Solids.cylinder(WALL, 4 * BALL, "wall", Frame(Vec3(0.0, 0.0, -2 * BALL), Vec3.X, Vec3.Y)).orThrow()
        val moved = Transform.translation(at)
        return MassProperties.of(Booleans.subtract(ball().transformed(moved), wall.transformed(moved)).orThrow()).volume
    }

    @Test
    fun aSliverFarFromTheOriginMeasuresAsItDoesAtTheOrigin() {
        val near = capped(Vec3.ZERO)
        val far = capped(Vec3(FAR, 0.0, 0.0))
        assertTrue(near > 0.0 && abs(far - near) <= SAME * near, "$far a metre off, $near at the origin")
    }
}
