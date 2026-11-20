package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test

private const val ROUND = 4.0

/** The tolerance a file's part is worked at where its edges lie a micron off its faces, as a 3D-printed case's do. */
private val FILE = Tolerance(linear = 1.185e-3)

/**
 * A pocket's inside corner filled as a floor round and a corner ball fill it, beside a hole across the top whose wall
 * passes just beyond the ball's centre: the round and the ball touch along a circle, and the curve where the hole meets
 * the round touches the ball where it crosses that circle. Met there at a point every micron, it was split at several
 * vertices a micron or two apart, and taking the hole out of the filled corner again could not tell which side the
 * sliver faces between them lay on.
 */
class CornerBallHoleTest {
    private val ballCentre = Vec3(-36.0, 14.0, 7.0)

    private fun box(size: Vec3, at: Vec3, name: String) = Solids.box(size, name, Frame(at, Vec3.X, Vec3.Y), FILE).orThrow()

    private fun cylinder(radius: Double, height: Double, frame: Frame, name: String) =
        Solids.cylinder(radius, height, name, frame, FILE).orThrow()

    private val ball: Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, -ROUND),
                listOf(Segment.ArcTo(Vec2(0.0, ROUND), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -ROUND))),
            ),
        ),
        Frame(ballCentre, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "ball",
        FILE,
    ).orThrow()

    /** The filled corner with the hole cut through it, and the hole's piece within the ball's box. */
    private fun filled(holeX: Double, holeZ: Double): Pair<Body, Body> {
        val hole = cylinder(2.2, 8.0, Frame(Vec3(holeX, 4.0, holeZ), Vec3.Z, Vec3.X), "hole")
        val block = box(Vec3(26.0, 26.0, 8.0), Vec3(-46.0, 4.0, 0.0), "block")
        val pocketed = Booleans.subtract(block, box(Vec3(16.0, 14.0, 6.0), Vec3(-40.0, 10.0, 3.0), "pocket"), FILE).orThrow()
        val sharp = Booleans.subtract(pocketed, hole, FILE).orThrow()
        val ballBox = box(Vec3(ROUND, ROUND, ROUND), Vec3(-40.0, 10.0, 3.0), "corner")
        val cornerFill = Booleans.subtract(ballBox, ball, FILE).orThrow()
        val roundFill = Booleans.subtract(
            box(Vec3(8.0, ROUND, ROUND), Vec3(-36.0, 10.0, 3.0), "floor"),
            cylinder(ROUND, 12.0, Frame(Vec3(-37.0, 14.0, 7.0), Vec3.Y, Vec3.Z), "round"),
            FILE,
        ).orThrow()
        val rounded = Booleans.subtract(Booleans.union(sharp, roundFill, FILE).orThrow(), hole, FILE).orThrow()
        val cornered = Booleans.union(rounded, cornerFill, FILE).orThrow()
        return cornered to Booleans.intersect(ballBox, hole, FILE).orThrow()
    }

    private fun assertHoleCutAgain(holeX: Double, holeZ: Double) {
        val (cornered, holeInCorner) = filled(holeX, holeZ)
        val hole = cylinder(2.2, 8.0, Frame(Vec3(holeX, 4.0, holeZ), Vec3.Z, Vec3.X), "hole")
        val whole = volume(Booleans.subtract(cornered, hole, FILE).orThrow())
        val cut = volume(Booleans.subtract(cornered, holeInCorner, FILE).orThrow())
        assertNear(whole, cut, what = "the hole's piece in the corner takes what the whole hole takes:")
    }

    private fun volume(body: Body) = MassProperties.of(body).volume

    @Test
    fun aHoleBelowTheBallsTopIsCutFromTheFilledCornerAgain() = assertHoleCutAgain(-34.121, 7.88)

    @Test
    fun aHoleLevelWithTheTopIsCutFromTheFilledCornerAgain() = assertHoleCutAgain(-34.15, 8.0)
}
