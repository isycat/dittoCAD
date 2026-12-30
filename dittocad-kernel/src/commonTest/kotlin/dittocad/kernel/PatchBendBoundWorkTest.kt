package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Parameter-patch curvature bounds ([dittocad.kernel.geometry.SurfaceBends.boundOver]) stay proven everywhere on
 * free-form, rational, pole-closing and offset B-splines, separate smooth sub-patches from a distant centre of
 * curvature within the same knot span, and do work that does not grow with unrelated spans of the surface.
 */
class PatchBendBoundWorkTest {
    /**
     * A single-span cubic surface whose curvature along u rises past `1 / OFFSET_DIST` near u = 1 while staying gentle
     * near u = 0: its offset reaches a centre of curvature inside the span, yet stays smooth on the low-u side.
     */
    private fun ridgeCrossingSpan(): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val profile = listOf(
            Vec3(0.0, 0.0, 0.0),
            Vec3(0.35, 0.0, 0.02),
            Vec3(0.72, 0.0, 0.25),
            Vec3(0.85, 0.0, 0.85),
        )
        val net = profile.map { p -> (0..3).map { j -> p + Vec3(0.0, j * 0.4, 0.0) } }
        return BSplineSurface(3, 3, knots, knots, net)
    }

    /** A cubic surface with [spans] knot spans along u whose first span is [ridgeCrossingSpan] and the rest run flat along +x. */
    private fun multiSpanRidgeSurface(spans: Int): BSplineSurface {
        val base = ridgeCrossingSpan()
        val uControls = spans + 3
        val knotsU = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val knotsV = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val net = List(uControls) { i ->
            if (i < 4) {
                base.net[i]
            } else {
                val x = 0.85 + (i - 3) * 2.0
                (0..3).map { j -> Vec3(x, j * 0.4, 0.85) }
            }
        }
        return BSplineSurface(3, 3, knotsU, knotsV, net)
    }

    private fun sphere(): BSplineSurface {
        val h = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val roundWeights = List(9) { if (it % 2 == 0) 1.0 else h }
        val meridian = listOf(0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
        val meridianWeights = List(5) { if (it % 2 == 0) 1.0 else h }
        val net = round.map { (x, y) -> meridian.map { (r, z) -> Vec3(x * r * SPHERE_R, y * r * SPHERE_R, z * SPHERE_R) } }
        val weights = roundWeights.map { a -> meridianWeights.map { a * it } }
        val ku = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
        val kv = listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0)
        return BSplineSurface(2, 2, ku, kv, net, weights)
    }

    @Test
    fun boundOverIsAtLeastTheTrueBendEverywhere() {
        val random = Random(19)
        listOf(ridgeCrossingSpan(), sphere()).forEach { surface ->
            val bends = surface.bends
            repeat(SAMPLES) {
                val u0 = random.nextDouble(0.0, 0.8)
                val v0 = random.nextDouble(0.05, 0.8)
                val u1 = (u0 + random.nextDouble(0.02, 0.2)).coerceAtMost(1.0)
                val v1 = (v0 + random.nextDouble(0.02, 0.15)).coerceAtMost(0.95)
                val low = Vec2(u0, v0)
                val high = Vec2(u1, v1)
                val mid = (low + high) * 0.5
                val centre = surface.point(mid)
                val reach = listOf(low, high, Vec2(low.x, high.y), Vec2(high.x, low.y)).maxOf { surface.point(it).distanceTo(centre) }
                val bound = bends.boundOver(low, high, reach)
                val actual = max(surface.curvature(mid), max(surface.curvature(low), surface.curvature(high)))
                assertTrue(bound >= actual * (1.0 - ROUND_TOL), "at [$low..$high]: bound $bound under $actual")
            }
        }
    }

    @Test
    fun offsetPatchAwayFromCentreOfCurvatureGetsFiniteBoundAndFewCells() {
        val base = ridgeCrossingSpan()
        val offset = OffsetSurface(base, OFFSET_DIST)
        val low = Vec2(0.0, 0.2)
        val high = Vec2(0.15, 0.8)
        val mid = (low + high) * 0.5
        val centre = offset.point(mid)
        val reach = listOf(low, high, Vec2(low.x, high.y), Vec2(high.x, low.y)).maxOf { offset.point(it).distanceTo(centre) }
        val patchBound = offset.bends.boundOver(low, high, reach)
        assertTrue(patchBound.isFinite(), "sub-patch away from the centre of curvature must have a finite bound: $patchBound")

        val cutPlane = Plane(Frame(centre, Vec3.Y, Vec3.Z))
        val region = Aabb(centre - Vec3(REGION_HALF, REGION_HALF, REGION_HALF), centre + Vec3(REGION_HALF, REGION_HALF, REGION_HALF))
        val cellsBefore = TracingWork.cells
        val result = assertIs<SurfaceIntersection.Curves>(intersect(Meet(cutPlane, offset, Tolerance.DEFAULT, region, null), null) { true })
        val cells = TracingWork.cells - cellsBefore
        assertTrue(result.curves.isNotEmpty(), "plane through smooth part of offset must produce an intersection curve")
        assertTrue(cells < MAX_SMOOTH_CELLS, "smooth offset-plane trace should take few cells, took $cells")
        val curve = result.curves.first()
        val sample = curve.point(curve.parameter(centre))
        assertTrue(abs(cutPlane.signedDistance(sample)) <= Tolerance.DEFAULT.linear * 10.0, "traced curve lies on plane")
        assertTrue(abs(offset.signedDistance(sample)) <= Tolerance.DEFAULT.linear * 10.0, "traced curve lies on offset")
    }

    @Test
    fun patchBendAndTraceWorkDoNotGrowWithUnrelatedSpans() {
        fun measured(spans: Int): Pair<Long, Long> {
            val base = multiSpanRidgeSurface(spans)
            val offset = OffsetSurface(base, OFFSET_DIST)
            val low = Vec2(0.0, 0.2)
            val high = Vec2(0.15, 0.8)
            val mid = (low + high) * 0.5
            val centre = offset.point(mid)
            val reach = listOf(low, high, Vec2(low.x, high.y), Vec2(high.x, low.y)).maxOf { offset.point(it).distanceTo(centre) }
            val piecesBefore = TracingWork.pieces
            val bound = offset.bends.boundOver(low, high, reach)
            assertTrue(bound.isFinite())
            val boundPieces = TracingWork.pieces - piecesBefore

            val cutPlane = Plane(Frame(centre, Vec3.Y, Vec3.Z))
            val region = Aabb(centre - Vec3(REGION_HALF, REGION_HALF, REGION_HALF), centre + Vec3(REGION_HALF, REGION_HALF, REGION_HALF))
            val cellsBefore = TracingWork.cells
            val result = assertIs<SurfaceIntersection.Curves>(
                intersect(Meet(cutPlane, offset, Tolerance.DEFAULT, region, null), null) { true },
            )
            assertTrue(result.curves.isNotEmpty())
            return boundPieces to (TracingWork.cells - cellsBefore)
        }
        assertEquals(measured(SMALL_SPANS), measured(LARGE_SPANS), "work must stay constant from 10 to 1,000 spans")
    }

    private companion object {
        const val OFFSET_DIST = 0.5
        const val SPHERE_R = 8.0
        const val SAMPLES = 120
        const val ROUND_TOL = 1e-9
        const val REGION_HALF = 0.25
        const val MAX_SMOOTH_CELLS = 2_000L
        const val SMALL_SPANS = 10
        const val LARGE_SPANS = 1_000
    }
}
