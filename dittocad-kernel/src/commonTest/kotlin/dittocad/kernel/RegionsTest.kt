package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Region
import dittocad.kernel.construct.RegionWork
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

    private fun volumeOf(profile: Profile, height: Double = 1.0): Double =
        MassProperties.of(Solids.extrude(profile, frame, height, "region").orThrow()).volume

    /** The volume of the drawing swept as a whole: the regions it fills. */
    private fun volume(outcome: Outcome<List<Region>>, height: Double = 1.0): Double =
        outcome.orThrow().filter { it.filled }.sumOf { volumeOf(it.profile, height) }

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
        val filled = Regions.of(corners, curves, frame).orThrow().filter { it.filled }.map { it.profile }
        assertEquals(2, filled.size)
        assertEquals(listOf(1, 0), filled.map { it.holes.size })
        assertNear(400.0 - PI * 36.0 + PI * 4.0, volume(Regions.of(corners, curves, frame)))
    }

    /** Regression case 2026-11-16: a loop drawn inside another, as inside a face's outline, could not be picked. */
    @Test
    fun theInsideOfALoopInsideAnotherIsARegionToo() {
        val curves = lines(0, 4) + Drawn.Circle(Vec2(10.0, 10.0), 6.0)
        val regions = Regions.of(square(20.0), curves, frame).orThrow()
        assertEquals(listOf(true, false), regions.map { it.filled }, "the plate with its hole, then the disc")
        val (plate, disc) = regions.map { it.profile }
        assertEquals(1, plate.holes.size)
        assertEquals(ProfileLoop.Round(Vec2(10.0, 10.0), 6.0), disc.outer)
        assertEquals(emptyList(), disc.holes)
        assertNear(400.0 - PI * 36.0, volumeOf(plate))
        assertNear(PI * 36.0, volumeOf(disc))
        assertNear(400.0 - PI * 36.0, volume(Regions.of(square(20.0), curves, frame)))
    }

    @Test
    fun loopsNestedAnyDepthAreEachARegionFilledByTurns() {
        // A square, a square inside it, a circle inside that and a circle inside that: four loops, one inside the next.
        val corners = square(40.0) + square(20.0, Vec2(10.0, 10.0))
        val curves = lines(0, 4) + lines(4, 4) + Drawn.Circle(Vec2(20.0, 20.0), 6.0) + Drawn.Circle(Vec2(20.0, 20.0), 2.0)
        val regions = Regions.of(corners, curves, frame).orThrow()
        assertEquals(4, regions.size)
        val areas = listOf(1600.0 - 400.0, 400.0 - PI * 36.0, PI * 36.0 - PI * 4.0, PI * 4.0)
        val byArea = regions.sortedByDescending { volumeOf(it.profile) }
        byArea.zip(areas).forEach { (region, area) -> assertNear(area, volumeOf(region.profile)) }
        assertEquals(listOf(true, false, true, false), byArea.map { it.filled })
        assertEquals(listOf(1, 1, 1, 0), byArea.map { it.profile.holes.size })
        // Together the regions cover the outer square once: none overlaps another, none is left out.
        assertNear(1600.0, regions.sumOf { volumeOf(it.profile) })
        assertNear(1600.0 - 400.0 + PI * 36.0 - PI * 4.0, volume(Regions.of(corners, curves, frame)))
    }

    @Test
    fun everyFaceOfABranchingDrawingInsideAnotherIsARegion() {
        // Inside a square, two squares side by side sharing a side: the ring round them, and each of the two.
        val inner = square(4.0, Vec2(4.0, 4.0)) + Vec2(12.0, 4.0) + Vec2(12.0, 8.0)
        val curves = lines(0, 4) + lines(4, 4) + Drawn.Line(5, 8) + Drawn.Line(8, 9) + Drawn.Line(9, 6)
        val regions = Regions.of(square(20.0) + inner, curves, frame).orThrow()
        assertEquals(listOf(true, false, false), regions.map { it.filled })
        assertEquals(listOf(1, 0, 0), regions.map { it.profile.holes.size })
        assertNear(400.0 - 32.0, volumeOf(regions.first().profile))
        regions.drop(1).forEach { assertNear(16.0, volumeOf(it.profile)) }
    }

    @Test
    fun loopsSideBySideInsideAnotherAreEachARegionAndAHole() {
        val corners = square(20.0) + square(4.0, Vec2(2.0, 2.0))
        val curves = lines(0, 4) + lines(4, 4) + Drawn.Circle(Vec2(14.0, 14.0), 3.0)
        val regions = Regions.of(corners, curves, frame).orThrow()
        assertEquals(listOf(true, false, false), regions.map { it.filled })
        assertEquals(2, regions.first().profile.holes.size)
        assertNear(400.0 - 16.0 - PI * 9.0, volume(Regions.of(corners, curves, frame)))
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
        val shared = Regions.of(corners, curves, frame).orThrow()
        assertEquals(2, shared.size)
        assertNear(200.0, volume(Regions.of(corners, curves, frame)))
        // Two squares touching at one corner: four curves meet there.
        val touching = square(10.0) + square(10.0, Vec2(10.0, 10.0)).drop(1)
        val corner = listOf(Drawn.Line(4, 5), Drawn.Line(5, 6), Drawn.Line(6, 2), Drawn.Line(2, 4))
        val bothCurves = lines(0, 4) + corner
        assertEquals(2, Regions.of(touching, bothCurves, frame).orThrow().size)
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
        return Regions.of(cut.corners, cut.curves, frame).orThrow().map { it.profile }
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

    /**
     * A drawing of 50 squares apart, 200 lines, is cut looking at each line with those its box meets: the four of its own
     * square at most, never all 19,900 pairs, and finds the 50 regions (owner, performance; counted, never timed).
     */
    @Test
    fun aDrawingOfManyShapesApartLooksAtEachCurveWithItsNeighboursAlone() {
        val corners = (0 until 50).flatMap { square(10.0, Vec2((it % 10) * 30.0, (it / 10) * 30.0)) }
        val curves = (0 until 50).flatMap { lines(4 * it, 4) }
        val before = RegionWork.pairs
        val regions = Regions.of(corners, curves, frame).orThrow()
        val looked = RegionWork.pairs - before
        assertEquals(50, regions.count { it.filled }, "every square a region")
        assertTrue(looked <= 50 * 6, "pairs of curves looked at: $looked")
    }
}
