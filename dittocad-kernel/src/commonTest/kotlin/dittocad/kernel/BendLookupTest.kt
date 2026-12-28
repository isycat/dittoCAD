package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BendLookup
import dittocad.kernel.geometry.BendLookupWork
import dittocad.kernel.geometry.SurfaceBends
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BendLookupTest {
    private fun strip(count: Int): BSplineSurface {
        val knots = listOf(0.0) + (0..count).map(Int::toDouble) + count.toDouble()
        val net = (0..count).map { i ->
            val x = i.toDouble()
            listOf(Vec3(x, 0.0, 0.0), Vec3(x, 0.5, sin(x) / 8), Vec3(x, 1.0, 0.0))
        }
        return BSplineSurface(1, 2, knots, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net)
    }

    @Test
    fun aStepInTheSameSpanReadsOneBoundAndTwoSideSamples() {
        for (count in listOf(10, 1000)) {
            val surface = strip(count)
            val bends = surface.bends
            val side = surface.sideBends
            val start = Vec2(2.4, 0.0)
            val next = Vec2(2.401, 0.0)
            val at = surface.point(Vec2(next.x, 0.5))
            val expected = bends.bound(surface.point(Vec2(start.x, 0.5)), 0.02)
            val rim = side.carriedNear(start, surface.point(start), 0.02)
            val nodes = BendLookupWork.nodes
            val reused = BendLookupWork.reused
            val before = BendLookupWork.candidates
            assertEquals(expected, bends.bound(at, 0.02))
            assertEquals(1L, BendLookupWork.candidates - before)
            assertTrue(bends.fits(at, 0.02) { it <= expected })
            assertEquals(2L, BendLookupWork.candidates - before)
            assertEquals(rim, side.carriedNear(next, surface.point(next), 0.02))
            assertEquals(4L, BendLookupWork.candidates - before)
            assertEquals(3L, BendLookupWork.reused - reused)
            assertEquals(nodes, BendLookupWork.nodes)
        }
    }

    @Test
    fun aGrowingReachAndOffsetsAgreeWithAFreshSearch() {
        val surface = strip(18)
        val point = surface.point(Vec2(2.75, 0.5))
        val moved = surface.point(Vec2(3.125, 0.5))
        for (at in listOf(point, moved, point)) {
            for (reach in listOf(0.01, 0.25, 0.5, 6.0, 0.0)) {
                checkOffsets(surface, at, reach)
            }
        }
    }

    private fun checkOffsets(surface: BSplineSurface, at: Vec3, reach: Double) {
        for (offset in listOf(0.0, 0.125, -0.125)) {
            val read = surface.bends.offset(offset)
            val expected = SurfaceBends.of(surface).offset(offset).bound(at, reach)
            assertEquals(expected, read.bound(at, reach))
            assertTrue(read.fits(at, reach) { it <= expected })
            if (expected > 0.0) assertFalse(read.fits(at, reach) { it < expected })
        }
    }

    @Test
    fun aNestedLookupDoesNotReplaceTheOuterCandidates() {
        val hulls = listOf(Vec3.ZERO, Vec3.ZERO, Vec3.X).map { Aabb(it, it) }
        val lookup = BendLookup.Spans(BoxTree(hulls), hulls)
        repeat(2) {
            val seen = mutableSetOf<Int>()
            assertFalse(
                lookup.any(Vec3.ZERO, 0.0) { at ->
                    seen += at
                    assertTrue(lookup.any(Vec3.X, 0.0) { it == 2 })
                    false
                },
            )
            assertEquals(setOf(0, 1), seen)
        }
    }

    @Test
    fun aStoppedSearchCannotHideAnotherSheetOrAnExactTouch() {
        val points = listOf(Vec3.ZERO, Vec3.ZERO, Vec3.X, -Vec3.X, Vec3.Y, -Vec3.Y, Vec3.Z, -Vec3.Z)
        val hulls = points.map { Aabb(it, it) }
        val lookup = BendLookup.Spans(BoxTree(hulls), hulls)
        assertTrue(lookup.any(Vec3.ZERO, 0.0) { true })
        fun found(p: Vec3, reach: Double): Set<Int> = buildSet {
            lookup.any(p, reach) {
                if (points[it].distanceTo(p) <= reach) add(it)
                false
            }
        }
        assertEquals(setOf(0, 1), found(Vec3.ZERO, 0.0))
        assertEquals(points.indices.toSet(), found(Vec3.ZERO, 1.0))
        for (point in points.drop(2)) {
            assertEquals(setOf(0, 1), found(Vec3.ZERO, 0.0))
            assertEquals(setOf(points.indexOf(point)), found(point, 0.0))
        }
    }
}
