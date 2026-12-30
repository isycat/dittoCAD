package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.CrossingGroup
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WedgeWork
import dittocad.kernel.construct.disjointBatches
import dittocad.kernel.construct.lessCrossings
import dittocad.kernel.construct.openRegion
import dittocad.kernel.construct.subtractOpenings
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WedgeBatchCutTest {
    private val fit = Tolerance.DEFAULT

    private fun barWedge(length: Double, frame: Frame = Frame.WORLD): Body {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(length, 0.0), Vec2(length, 2.0), Vec2(0.0, 2.0)))
        return Solids.extrude(profile, frame, 2.0, "wedge", fit).orThrow()
    }

    private fun roundedGroove(centerX: Double, width: Double, name: String, frame: Frame = Frame.WORLD): CrossingGroup {
        val half = width / 2.0
        val rootY = 1.2
        val start = Vec2(centerX + half, rootY)
        val path = ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(centerX + half, 4.0)),
                Segment.LineTo(Vec2(centerX - half, 4.0)),
                Segment.LineTo(Vec2(centerX - half, rootY)),
                Segment.ArcTo(start, Vec2(centerX, rootY), counterclockwise = true),
            ),
        )
        val origin = frame.origin + frame.z * 0.5
        val groove = Solids.extrude(Profile(path), Frame(origin, frame.x, frame.y), 3.0, name, fit).orThrow()
        val kept = groove.faces.filterNot { it.name.value.endsWith(".top") || it.name.value.endsWith(".side1") }.map {
            Face(it.surface, !it.forward, it.loops.map { loop -> loop.reversed() }, it.name)
        }
        return CrossingGroup(kept, kept)
    }

    private fun sequential(wedge: Body, groups: List<CrossingGroup>): Body = groups.fold(wedge) { left, group ->
        val open = openRegion(group, left.bounds, fit) ?: return@fold left
        Booleans.subtract(left, open, fit).orThrow()
    }

    private fun assertExactParity(expected: Body, actual: Body) {
        assertEquals(emptyList(), BodyCheck.findings(actual).map { it.message })
        assertEquals(expected.faces.size, actual.faces.size, "face count matches sequential subtraction")
        assertEquals(
            expected.faces.map { it.name.value }.sorted(),
            actual.faces.map { it.name.value }.sorted(),
            "face names match sequential subtraction",
        )
        assertEquals(expected.edges.size, actual.edges.size, "edge count matches sequential subtraction")
        assertNear(checkedProperties(expected).volume, checkedProperties(actual).volume, 1e-6, "volume matches sequential subtraction")
    }

    @Test
    fun batchedDisjointGroovesMatchSequentialOnStraightAndRotatedFrames() {
        val straight = Frame.WORLD
        val angle = 0.65
        val tilt = 0.35
        val rx = Vec3(cos(angle), sin(angle), 0.0)
        val ry = Vec3(-sin(angle) * cos(tilt), cos(angle) * cos(tilt), sin(tilt))
        val rotated = Frame(Vec3(3.0, -2.0, 1.5), rx, ry)
        for (frame in listOf(straight, rotated)) {
            val wedge = barWedge(20.0, frame)
            val groups = (0 until 4).map { i -> roundedGroove(2.5 + i * 5.0, 1.0, "g$i", frame) }
            val expected = sequential(wedge, groups)
            val work = WedgeWork()
            val batched = lessCrossings(wedge, groups, fit, work)
            assertExactParity(expected, batched)
            val openWork = WedgeWork()
            val opens = groups.mapNotNull { openRegion(it, wedge.bounds, fit, openWork) }
            assertEquals(1, disjointBatches(opens, Booleans.reachOf(wedge, opens.first(), fit), fit).size)
            assertEquals(1, work.booleans - openWork.booleans, "4 disjoint grooves subtract in 1 compound Boolean")
        }
    }

    @Test
    fun touchingGroovesAreNeverBatchedTogetherAndKeepExactParity() {
        val wedge = barWedge(12.0)
        val left = roundedGroove(5.0, 2.0, "left")
        val right = roundedGroove(7.0, 2.0, "right")
        val groups = listOf(left, right)
        val openWork = WedgeWork()
        val opens = groups.mapNotNull { openRegion(it, wedge.bounds, fit, openWork) }
        val batches = disjointBatches(opens, Booleans.reachOf(wedge, opens.first(), fit), fit)
        assertEquals(2, batches.size, "touching grooves at x=6.0 must stay in separate batches")
        val expected = sequential(wedge, groups)
        val work = WedgeWork()
        val actual = lessCrossings(wedge, groups, fit, work)
        assertEquals(2, work.booleans - openWork.booleans, "two touching grooves run two sequential subtractions")
        assertExactParity(expected, actual)
    }

    @Test
    fun lessCrossingsBooleanCountStaysConstantAtTenAndOneHundredGrooves() {
        fun runsFor(count: Int): Pair<Int, Long> {
            val spacing = 3.0
            val wedge = barWedge(count * spacing + 4.0)
            val groups = (0 until count).map { i -> roundedGroove(2.5 + i * spacing, 1.0, "slot$i") }
            val opens = groups.mapNotNull { openRegion(it, wedge.bounds, fit) }
            val work = WedgeWork()
            val before = Booleans.runs
            val made = subtractOpenings(wedge, opens, fit, work)
            val runs = Booleans.runs - before
            assertEquals(emptyList(), BodyCheck.findings(made).map { it.message })
            assertTrue(checkedProperties(made).volume < checkedProperties(wedge).volume)
            return work.booleans to runs
        }
        val (work10, runs10) = runsFor(10)
        val (work100, runs100) = runsFor(100)
        assertEquals(1, work10, "10 disjoint grooves subtract in 1 compound Boolean")
        assertEquals(1, work100, "100 disjoint grooves subtract in 1 compound Boolean")
        assertEquals(1L, runs10, "10 disjoint grooves run 1 subtraction Boolean")
        assertEquals(1L, runs100, "100 disjoint grooves run 1 subtraction Boolean")
    }
}
