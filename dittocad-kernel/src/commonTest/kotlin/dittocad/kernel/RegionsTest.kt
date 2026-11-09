package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Regions
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.cut
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Regions found from drawn curves: loops closed through shared corners, nested into outlines and holes. */
class RegionsTest {
    private val frame = Frame.WORLD

    private fun square(size: Double, at: Vec2 = Vec2(0.0, 0.0)) = listOf(
        at,
        at + Vec2(size, 0.0),
        at + Vec2(size, size),
        at + Vec2(0.0, size),
    )

    private fun lines(first: Int, count: Int) = (0 until count).map { Drawn.Line(first + it, first + (it + 1) % count) }

    private fun volume(outcome: Outcome<List<Profile>>, height: Double = 1.0): Double {
        val profiles = assertIs<Outcome.Done<List<Profile>>>(outcome).value
        return profiles.sumOf { MassProperties.of(Solids.extrude(it, frame, height, "region").orThrow()).volume }
    }

    @Test
    fun aClosedLoopBoundsOneRegionWhicheverWayItsCurvesRun() {
        val corners = square(10.0)
        val curves = listOf(Drawn.Line(0, 1), Drawn.Line(2, 1), Drawn.Line(2, 3), Drawn.Line(0, 3))
        assertNear(100.0, volume(Regions.of(corners, curves, frame)))
    }

    @Test
    fun aCircleInsideAnOutlineIsAHoleAndOneInsideThatHoleARegionOfItsOwn() {
        val corners = square(20.0)
        val curves = lines(0, 4) + Drawn.Circle(Vec2(10.0, 10.0), 6.0) + Drawn.Circle(Vec2(10.0, 10.0), 2.0)
        val profiles = assertIs<Outcome.Done<List<Profile>>>(Regions.of(corners, curves, frame)).value
        assertEquals(2, profiles.size)
        assertEquals(listOf(1, 0), profiles.map { it.holes.size })
        assertNear(400.0 - PI * 36.0 + PI * 4.0, volume(Regions.of(corners, curves, frame)))
    }

    @Test
    fun aSlotOfTwoLinesAndTwoArcsBoundsItsArea() {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(20.0, 10.0), Vec2(0.0, 10.0))
        val curves = listOf(
            Drawn.Line(0, 1),
            Drawn.Arc(1, 2, Vec2(20.0, 5.0)),
            Drawn.Line(2, 3),
            Drawn.Arc(3, 0, Vec2(0.0, 5.0)),
        )
        assertNear(200.0 + PI * 25.0, volume(Regions.of(corners, curves, frame)))
    }

    @Test
    fun separateLoopsAreSeparateRegions() {
        val corners = square(5.0) + square(5.0, Vec2(10.0, 0.0))
        assertNear(50.0, volume(Regions.of(corners, lines(0, 4) + lines(4, 4), frame)))
    }

    @Test
    fun anOpenEndIsNamedWhereItIs() {
        val corners = square(10.0)
        val failed = assertIs<Outcome.Failed>(Regions.of(corners, lines(0, 4).dropLast(1), frame)).failure
        assertTrue(failed.message.startsWith("the drawing is open"), failed.message)
        assertEquals(listOf(Vec3(0.0, 0.0, 0.0)), failed.at, "the first corner one curve ends at")
    }

    @Test
    fun crossingCurvesAreNamedWhereTheyCross() {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(10.0, 10.0), Vec2(10.0, 0.0), Vec2(0.0, 10.0))
        val failed = assertIs<Outcome.Failed>(Regions.of(corners, lines(0, 4), frame)).failure
        assertEquals("two curves of the drawing cross", failed.message)
        assertEquals(listOf(Vec3(5.0, 5.0, 0.0)), failed.at)
        val circleThroughEdge = lines(0, 4).let { Regions.of(square(10.0), it + Drawn.Circle(Vec2(10.0, 5.0), 2.0), frame) }
        assertIs<Outcome.Failed>(circleThroughEdge, "a circle across an outline crosses it")
    }

    @Test
    fun aCurveWithAFreeEndBoundsNothingAndIsPassedOver() {
        val corners = square(10.0) + Vec2(20.0, 0.0)
        assertNear(100.0, volume(Regions.of(corners, lines(0, 4) + Drawn.Line(1, 4), frame)))
    }

    @Test
    fun curvesThatBranchAtCornersBoundEachFaceTheyClose() {
        // Two squares side by side, sharing a side: three curves meet at two corners.
        val corners = square(10.0) + Vec2(20.0, 0.0) + Vec2(20.0, 10.0)
        val curves = lines(0, 4) + Drawn.Line(1, 4) + Drawn.Line(4, 5) + Drawn.Line(5, 2)
        val shared = assertIs<Outcome.Done<List<Profile>>>(Regions.of(corners, curves, frame)).value
        assertEquals(2, shared.size)
        assertNear(200.0, volume(Regions.of(corners, curves, frame)))
        // Two squares touching at one corner: four curves meet there.
        val touching = square(10.0) + square(10.0, Vec2(10.0, 10.0)).drop(1)
        val corner = listOf(Drawn.Line(4, 5), Drawn.Line(5, 6), Drawn.Line(6, 2), Drawn.Line(2, 4))
        val bothCurves = lines(0, 4) + corner
        assertEquals(2, assertIs<Outcome.Done<List<Profile>>>(Regions.of(touching, bothCurves, frame)).value.size)
        assertNear(200.0, volume(Regions.of(touching, bothCurves, frame)))
    }

    @Test
    fun loopsCountTheirArcsInTheirArea() {
        val half = ProfileLoop.Path(
            Vec2(-5.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(5.0, 0.0)),
                Segment.ArcTo(Vec2(-5.0, 0.0), Vec2(0.0, 0.0), counterclockwise = true),
            ),
        )
        assertNear(PI * 25.0 / 2, half.signedArea())
    }

    private fun assertNear(expected: Double, actual: Double) {
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, expected), "expected $expected, got $actual")
    }

    @Test
    fun aDrawingWithAPositionThatIsNoNumberIsRefused() {
        val corners = square(10.0).mapIndexed { index, corner -> if (index == 2) Vec2(Double.NaN, corner.y) else corner }
        val failure = assertIs<Outcome.Failed>(Regions.of(corners, lines(0, 4), frame)).failure
        assertEquals(FailureKind.INVALID_INPUT, failure.kind, failure.message)
        assertEquals(listOf(frame.origin), failure.at)
    }

    /** An arc around a centre that is no number has no turn to find: it is refused, not turned round and round. */
    @Test
    fun anExtrusionOfAProfileThatIsNoNumberIsRefused() {
        val arc = ProfileLoop.Path(
            Vec2(10.0, 0.0),
            listOf(Segment.ArcTo(Vec2(-10.0, 0.0), Vec2(Double.NaN, 0.0), true), Segment.LineTo(Vec2(10.0, 0.0))),
        )
        val failure = assertIs<Outcome.Failed>(Solids.extrude(Profile(arc), frame, 1.0, "arc")).failure
        assertEquals(FailureKind.INVALID_INPUT, failure.kind, failure.message)
        val deep = assertIs<Outcome.Failed>(
            Solids.extrude(Profile(ProfileLoop.Round(Vec2(0.0, 0.0), 5.0)), frame, Double.NaN, "deep"),
        ).failure
        assertEquals(FailureKind.INVALID_INPUT, deep.kind, deep.message)
    }

    private fun regionsCut(corners: List<Vec2>, curves: List<Drawn>): List<Profile> {
        val cut = Regions.cut(corners, curves)
        return assertIs<Outcome.Done<List<Profile>>>(Regions.of(cut.corners, cut.curves, frame)).value
    }

    @Test
    fun twoOverlappingCirclesMakeThreeRegions() {
        val regions = regionsCut(emptyList(), listOf(Drawn.Circle(Vec2(0.0, 0.0), 5.0), Drawn.Circle(Vec2(6.0, 0.0), 5.0)))
        assertEquals(3, regions.size, "each circle's own part and the lens they share")
        // Together they cover the two circles once each, the lens once.
        val total = regions.sumOf { MassProperties.of(Solids.extrude(it, frame, 1.0, "r").orThrow()).volume }
        // Two circles of radius 5, 6 apart, overlap in a lens of 2 r² acos(d / 2r) - (d / 2) √(4r² - d²).
        val lens = 2 * 25 * kotlin.math.acos(6.0 / 10.0) - 3.0 * kotlin.math.sqrt(100.0 - 36.0)
        assertTrue(abs(total - (2 * PI * 25 - lens)) < 1e-6, "the union's area: $total")
    }

    @Test
    fun aLineAcrossACircleSplitsItInTwo() {
        val regions = regionsCut(listOf(Vec2(-10.0, 1.0), Vec2(10.0, 1.0)), listOf(Drawn.Circle(Vec2(0.0, 0.0), 5.0), Drawn.Line(0, 1)))
        assertEquals(2, regions.size)
    }

    @Test
    fun twoCrossingRectanglesMakeFiveRegions() {
        // A wide one and a tall one crossing in a plus: the middle they share, and two arms of each.
        val wide = listOf(Vec2(0.0, 4.0), Vec2(20.0, 4.0), Vec2(20.0, 8.0), Vec2(0.0, 8.0))
        val tall = listOf(Vec2(8.0, 0.0), Vec2(12.0, 0.0), Vec2(12.0, 12.0), Vec2(8.0, 12.0))
        val regions = regionsCut(wide + tall, lines(0, 4) + lines(4, 4))
        assertEquals(5, regions.size)
    }
}
