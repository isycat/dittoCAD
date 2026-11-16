package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Regions
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Regions bounded by a B-spline, as a formula's curve is drawn, revolved and swept along paths, each against Pappus:
 * the area times how far its centroid travels.
 */
class CurveSweepTest {
    /**
     * The region under a cubic hump from [x0] to [x0] + [width], [height] high, over the x axis: its area two thirds of
     * width times height, its centroid halfway across.
     */
    private fun hump(x0: Double, width: Double, height: Double): Profile {
        val top = height * 4 / 3
        val curve = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(x0 + width, 0.0, 0.0), Vec3(x0 + width * 2 / 3, top, 0.0), Vec3(x0 + width / 3, top, 0.0), Vec3(x0, 0.0, 0.0)),
        )
        val corners = listOf(Vec2(x0, 0.0), Vec2(x0 + width, 0.0))
        return when (val regions = Regions.of(corners, listOf(Drawn.Line(0, 1), Drawn.Curve(1, 0, curve)), Frame.WORLD)) {
            is Outcome.Done -> regions.value.single().profile
            is Outcome.Failed -> fail(regions.failure.message)
        }
    }

    private fun volume(outcome: Outcome<Body>): Double {
        val body = when (outcome) {
            is Outcome.Done -> outcome.value
            is Outcome.Failed -> fail(outcome.failure.message)
        }
        assertEquals(emptyList(), BodyCheck.findings(body))
        return MassProperties.of(body).volume
    }

    private val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    @Test
    fun aHumpTurnedAWholeTurnSweepsItsAreaRoundItsCentroid() {
        val area = 2.0 / 3 * 30 * 15
        assertNear(
            2 * PI * 25 * area,
            volume(Solids.revolve(hump(10.0, 30.0, 15.0), Frame.WORLD, yAxis, 2 * PI, "r")),
            1e-9,
            "turned whole",
        )
    }

    @Test
    fun aHumpTurnedAQuarterIsClosedByItsProfileAtEitherEnd() {
        val area = 2.0 / 3 * 30 * 15
        assertNear(
            PI / 2 * 25 * area,
            volume(Solids.revolve(hump(10.0, 30.0, 15.0), Frame.WORLD, yAxis, PI / 2, "r")),
            1e-9,
            "turned a quarter",
        )
    }

    @Test
    fun aHumpReachingTheAxisIsNotTurnedYetAndSaysSo() {
        val failed = assertIs<Outcome.Failed>(Solids.revolve(hump(0.0, 30.0, 15.0), Frame.WORLD, yAxis, 2 * PI, "r")).failure
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failed.kind)
        assertTrue(failed.message.startsWith("turning a curve that reaches the axis"), failed.message)
    }

    @Test
    fun aHumpSweptAlongALineIsItsAreaTimesTheLength() {
        val path = SweepPath(Vec3.ZERO, listOf(PathPiece.LineTo(Vec3(0.0, 0.0, 25.0))))
        assertNear(
            2.0 / 3 * 20 * 10 * 25,
            volume(Solids.sweep(hump(-10.0, 20.0, 10.0), Frame.WORLD, path, "s")),
            1e-9,
            "swept along a line",
        )
    }

    @Test
    fun aHumpSweptRoundAnElbowFollowsItsCentroid() {
        // Up 30, a quarter bend of radius 20 about +y, then 30 along +x: the hump's centroid, on x = 0, turns 20 from the bend's axis.
        val elbow = SweepPath(
            Vec3.ZERO,
            listOf(
                PathPiece.LineTo(Vec3(0.0, 0.0, 30.0)),
                PathPiece.ArcTo(Vec3(20.0, 0.0, 50.0), Vec3(20.0, 0.0, 30.0), Vec3.Y),
                PathPiece.LineTo(Vec3(50.0, 0.0, 50.0)),
            ),
        )
        val area = 2.0 / 3 * 20 * 10
        assertNear(
            area * (60 + PI / 2 * 20),
            volume(Solids.sweep(hump(-10.0, 20.0, 10.0), Frame.WORLD, elbow, "s")),
            1e-9,
            "swept round an elbow",
        )
    }
}
