package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Drawn
import dittocad.kernel.construct.Found
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RegionMemory
import dittocad.kernel.construct.RegionWork
import dittocad.kernel.construct.Regions
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.found
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Sketch edges that lie on one another, partly, wholly or running opposite ways, are one edge: every area they close is
 * a region of its own, and one place that bounds nothing takes no other region away.
 */
class OverlappingEdgesTest {
    private val frame = Frame.WORLD

    private fun rectangle(low: Vec2, high: Vec2) = listOf(low, Vec2(high.x, low.y), high, Vec2(low.x, high.y))

    private fun loop(first: Int, count: Int) = (0 until count).map { Drawn.Line(first + it, first + (it + 1) % count) }

    /** Each region's profile extruded alone, as Extrude takes one picked profile: its volume, the solid checked sound. */
    private fun extruded(profile: Profile, height: Double = 2.0): Double {
        val body = Solids.extrude(profile, frame, height, "picked").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(body))
        return MassProperties.of(body).volume / height
    }

    private fun areas(found: Found): List<Double> = found.regions.orThrow().map { extruded(it.profile) }.sorted()

    private fun assertAreas(expected: List<Double>, found: Found) {
        val actual = areas(found)
        assertEquals(expected.size, actual.size, "regions: $actual")
        expected.sorted().zip(actual).forEach { (want, got) -> assertNear(want, got, 1e-9 * want, "a region's area") }
        assertEquals(emptyList(), found.problems)
    }

    @Test
    fun twoRectanglesSharingPartOfAnEdgeBoundThreeRegionsEachExtrudedAlone() {
        val corners = rectangle(Vec2(-52.25, -40.5), Vec2(52.25, 40.5)) + rectangle(Vec2(10.0, -40.5), Vec2(80.0, 10.0))
        val found = Regions.found(corners, loop(0, 4) + loop(4, 4), frame)
        assertEquals(List(3) { true }, found.regions.orThrow().map { it.filled })
        assertAreas(listOf(104.5 * 81.0 - 42.25 * 50.5, 42.25 * 50.5, 27.75 * 50.5), found)
    }

    @Test
    fun edgesThatOverlapPartlyAreOneEdgeWhicheverWayEachRuns() {
        val corners = rectangle(Vec2(0.0, 0.0), Vec2(10.0, 10.0)) + rectangle(Vec2(5.0, 10.0), Vec2(15.0, 20.0))
        assertAreas(listOf(100.0, 100.0), Regions.found(corners, loop(0, 4) + loop(4, 4), frame))
        val reversed = loop(4, 4).map { Drawn.Line(it.to, it.from) }
        assertAreas(listOf(100.0, 100.0), Regions.found(corners, loop(0, 4) + reversed, frame))
    }

    @Test
    fun anEdgeDrawnTwiceOverIsOneEdgeWhicheverWayEachRuns() {
        // Two squares on one shared side, its corners joined: drawn once each way, and twice the same way.
        val corners = rectangle(Vec2(0.0, 0.0), Vec2(10.0, 10.0)) + listOf(Vec2(10.0, 20.0), Vec2(0.0, 20.0))
        val upper = listOf(Drawn.Line(3, 2), Drawn.Line(2, 4), Drawn.Line(4, 5), Drawn.Line(5, 3))
        assertAreas(listOf(100.0, 100.0), Regions.found(corners, loop(0, 4) + upper, frame))
        val sameWay = listOf(Drawn.Line(2, 3)) + upper.drop(1)
        assertAreas(listOf(100.0, 100.0), Regions.found(corners, loop(0, 4) + sameWay, frame))
    }

    @Test
    fun anEdgeWhollyOnALongerOneCutsItAtItsEnds() {
        // A small square standing on the middle of a larger one's top side.
        val corners = rectangle(Vec2(0.0, 0.0), Vec2(30.0, 10.0)) + rectangle(Vec2(10.0, 10.0), Vec2(20.0, 20.0))
        assertAreas(listOf(300.0, 100.0), Regions.found(corners, loop(0, 4) + loop(4, 4), frame))
    }

    @Test
    fun arcsOnOneCircleThatOverlapAreOneArc() {
        // An upper half disc and a left half disc of one circle: they share the upper left quarter's arc.
        val corners = listOf(Vec2(10.0, 0.0), Vec2(-10.0, 0.0), Vec2(0.0, 10.0), Vec2(0.0, -10.0))
        val centre = Vec2(0.0, 0.0)
        val curves = listOf(
            Drawn.Arc(0, 1, centre),
            Drawn.Line(1, 0),
            Drawn.Arc(2, 3, centre),
            Drawn.Line(3, 2),
        )
        assertAreas(List(3) { 25.0 * PI }, Regions.found(corners, curves, frame))
    }

    @Test
    fun aCircleDrawnTwiceIsOneCircle() {
        val found = Regions.found(emptyList(), listOf(Drawn.Circle(Vec2(0.0, 0.0), 5.0), Drawn.Circle(Vec2(0.0, 0.0), 5.0)), frame)
        assertAreas(listOf(25.0 * PI), found)
    }

    @Test
    fun aPlaceThatBoundsNothingTakesNoOtherRegionAway() {
        // Inside a square, a line and a straight curve back between the same two corners: a loop round no area.
        val corners = rectangle(Vec2(0.0, 0.0), Vec2(10.0, 10.0)) + listOf(Vec2(2.0, 5.0), Vec2(8.0, 5.0))
        val straight = BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(Vec3(8.0, 5.0, 0.0), Vec3(2.0, 5.0, 0.0)))
        val curves = loop(0, 4) + Drawn.Line(4, 5) + Drawn.Curve(5, 4, straight)
        val found = Regions.found(corners, curves, frame)
        assertNear(100.0, areas(found).single(), 1e-9, "the square's area")
        assertTrue(found.problems.isNotEmpty(), "the loop round no area is named")
        assertEquals(setOf("a loop encloses no area"), found.problems.map { it.message }.toSet())
        assertIs<Outcome.Failed>(Regions.of(corners, curves, frame), "the drawing found whole still fails there")
    }

    /**
     * A drag step that moves one of many pairs of overlapping rectangles cuts and looks round that pair alone: the
     * pairs of curves asked and the parts found are the same for 10 pairs as for 1,000 (scales with the moved part).
     */
    @Test
    fun movingOnePairOfOverlappingRectanglesDoesTheSameWorkHoweverManyThereAre() {
        fun work(count: Int): Pair<Long, Long> {
            fun drawing(shift: Double) = (0 until count).flatMap { k ->
                val at = Vec2(k * 200.0, 0.0)
                val moved = if (k == 0) shift else 0.0
                rectangle(at + Vec2(-52.25, -40.5), at + Vec2(52.25, 40.5)) +
                    rectangle(at + Vec2(10.0 + moved, -40.5), at + Vec2(80.0 + moved, 10.0))
            }
            val curves = (0 until count * 2).flatMap { loop(it * 4, 4) }
            val memory = RegionMemory()
            memory.begin()
            Regions.found(drawing(0.0), curves, frame, memory)
            val (pairs, groups) = RegionWork.pairs to memory.groupsFound
            memory.begin()
            val found = Regions.found(drawing(1.0), curves, frame, memory)
            assertEquals(count * 3, found.regions.orThrow().size)
            return (RegionWork.pairs - pairs) to (memory.groupsFound - groups)
        }
        assertEquals(work(10), work(1_000))
    }
}
