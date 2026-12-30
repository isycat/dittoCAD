package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.ShellWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.cachedFoldsOffset
import dittocad.kernel.construct.cachedOffsetSurface
import dittocad.kernel.construct.fitOffsetSpline
import dittocad.kernel.construct.withShellScope
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FacePair
import dittocad.kernel.geometry.MEETINGS_KEPT
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.SurfaceMeetings
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.Wanted
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Counted work tests for shell speed optimizations:
 * - [SurfaceMeetings.cached] keeps surface intersections across trivial closed-form floods, sub-regions, and reversed pairs.
 * - [withShellScope] caches fitted B-spline offsets, OffsetSurface instances, fold checks, and their SurfaceBends.
 * - Hollowing a pierced shell scales only with that shell at 10 vs 1,000 unrelated solids.
 */
class ShellSpeedWorkTest {
    private val fit = Tolerance.DEFAULT

    @Test
    fun meetingCacheSurvivesClosedFormFloodAndReusesSubRegionsAndReversedPairs() {
        forgetLately()
        val spline = smoothPatch(spans = 6)
        val otherSpline = smoothPatch(spans = 6, shiftZ = 0.25, tilt = -0.05)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val wide = Aabb(Vec3(-0.5, -0.5, -0.5), Vec3(6.5, 2.5, 0.8))
        val narrow = Aabb(Vec3(0.5, 0.1, -0.2), Vec3(4.5, 1.9, 0.5))

        SurfaceMeetings.cached {
            val firstPlane = assertIs<SurfaceIntersection.Curves>(
                intersect(Meet(plane, spline, fit, wide, past = 0.2, within = "pairA"), Wanted("pairA", { false })) { true },
            )
            assertTrue(firstPlane.curves.isNotEmpty())
            val firstPair = assertIs<SurfaceIntersection.Curves>(
                intersect(
                    Meet(spline, otherSpline, fit, wide, past = 0.2, within = FacePair("a", "b")),
                    Wanted(FacePair("a", "b"), { false }),
                ) { true },
            )
            assertTrue(firstPair.curves.isNotEmpty())

            val floodCount = MEETINGS_KEPT + 100
            val cyl = Cylinder(Frame.WORLD, 3.0)
            for (i in 0 until floodCount) {
                val p1 = Plane(Frame(Vec3(0.0, 0.0, 10.0 + i), Vec3.X, Vec3.Y))
                val p2 = Plane(Frame(Vec3(10.0 + i, 0.0, 0.0), Vec3.Y, Vec3.Z))
                intersect(Meet(p1, p2, fit, wide, past = 0.0), null) { true }
                intersect(Meet(p1, cyl, fit, wide, past = 0.0), null) { true }
            }

            val meetingsBefore = TracingWork.meetings
            val cellsBefore = TracingWork.cells
            val exactAgain = intersect(
                Meet(plane, spline, fit, wide, past = 0.2, within = "pairOther"),
                Wanted("pairOther", { false }),
            ) { true }
            val subRegionReversed = intersect(
                Meet(spline, plane, fit, narrow, past = 0.1, within = "pairSub"),
                Wanted("pairSub", { false }),
            ) { true }
            val reversedSplines = intersect(
                Meet(otherSpline, spline, fit, wide, past = 0.2, within = FacePair("b", "a")),
                Wanted(FacePair("b", "a"), { false }),
            ) { true }

            assertEquals(firstPlane, exactAgain, "flood of trivial closed-form cuts does not evict traced meetings")
            assertEquals(firstPlane, subRegionReversed, "sub-region in reversed surface order hits covering cache")
            assertEquals(firstPair, reversedSplines, "reversed spline face pair hits scoped meeting cache")
            assertEquals(meetingsBefore, TracingWork.meetings, "zero extra surface meetings on scoped cache hits")
            assertEquals(cellsBefore, TracingWork.cells, "zero extra tracing cells on scoped cache hits")
        }
        forgetLately()
        assertEquals(0L, knotsKeptLately(), "no knots remain pinned after scoped meeting cache exits")
    }

    @Test
    fun shellScopeReusesFittedOffsetsOffsetSurfacesFoldsAndSurfaceBends() {
        val spline = smoothCubicPatch(spans = 4)
        val fitTol = Tolerance(1e-3, 1e-4)
        val probe = spline.point(Vec2(10.0, 5.0))

        withShellScope {
            val fitsBefore = ShellWork.fittedOffsets
            val fitted1 = assertNotNull(fitOffsetSpline(spline, -0.5, fitTol))
            val fitted2 = assertNotNull(fitOffsetSpline(spline, -0.5, fitTol))
            assertSame(fitted1, fitted2, "fitted offset spline is reused by identity across retries")
            assertEquals(fitsBefore + 1L, ShellWork.fittedOffsets, "OffsetSplineFitter runs once per surface and depth")

            val piecesBeforeFirst = TracingWork.pieces
            val bound1 = fitted1.bends.bound(probe, 0.5)
            val piecesFirst = TracingWork.pieces - piecesBeforeFirst
            assertTrue(piecesFirst > 0L, "first SurfaceBends query bounds span pieces")

            val piecesBeforeSecond = TracingWork.pieces
            val bound2 = fitted2.bends.bound(probe, 0.5)
            assertEquals(bound1, bound2)
            assertEquals(piecesBeforeSecond, TracingWork.pieces, "reused fitted offset does not recompute SurfaceBends pieces")

            val off1 = cachedOffsetSurface(spline, -0.5)
            val off2 = cachedOffsetSurface(spline, -0.5)
            assertSame(off1, off2, "OffsetSurface instance is reused across retries")
            off1.bends.bound(probe, 0.5)
            val offPiecesBefore = TracingWork.pieces
            off2.bends.bound(probe, 0.5)
            assertEquals(offPiecesBefore, TracingWork.pieces, "reused OffsetSurface shares SurfaceBends piece tree")

            val foldsBefore = ShellWork.foldsChecked
            val firstFold = cachedFoldsOffset(spline, -0.5)
            repeat(4) {
                assertEquals(firstFold, cachedFoldsOffset(spline, -0.5))
            }
            assertEquals(foldsBefore + 1L, ShellWork.foldsChecked, "foldsOffset is evaluated once per surface and depth")
        }
    }

    @Test
    fun hollowingPiercedShellAmongManyUnrelatedSolidsScalesOnlyWithTarget() {
        val target = piercedTarget()
        val expected = assertNotNull(DeMorganShell.hollow(target, WALL, setOf(FaceName("target.top")), "s", fit))
        assertTrue(BodyCheck.wholeSince(expected, listOf(target), fit))
        val targetVol = MassProperties.of(expected).volume
        val otherVol = OTHER_SIDE * OTHER_SIDE * OTHER_SIDE

        val (few, many) = listOf(FEW_BOXES, MANY_BOXES).map { count ->
            val body = withUnrelatedBoxes(piercedTarget(), count)
            assertTrue(body.fit <= fit.linear)
            body.facesOf
            forgetLately()
            val before = countedWork()
            val made = assertNotNull(DeMorganShell.hollow(body, WALL, setOf(FaceName("target.top")), "s", fit))
            val work = countedWork().zip(before) { now, was -> now - was }
            assertEquals(expected.faces.size + count * BOX_FACES, made.faces.size)
            assertNear(targetVol + count * otherVol, MassProperties.of(made).volume)
            assertTrue(BodyCheck.wholeSince(made, listOf(body), fit))
            work
        }
        assertTrue(few[0] > 0L, "Booleans ran for the pierced shell")
        assertEquals(
            few,
            many,
            "runs, pairs, edgePairs, meetings, cells, pieces, bendSearches, fittedOffsets, folds at $FEW_BOXES vs $MANY_BOXES",
        )
    }

    private fun piercedTarget(): Body {
        val outer = Solids.box(Vec3(TARGET_SIDE, TARGET_SIDE, TARGET_HEIGHT), "target", Frame.WORLD).orThrow()
        val hole = Solids.cylinder(
            HOLE_RADIUS,
            TARGET_HEIGHT + 4.0,
            "hole",
            Frame(Vec3(TARGET_SIDE / 2.0, TARGET_SIDE / 2.0, -2.0), Vec3.X, Vec3.Y),
        ).orThrow()
        return Booleans.subtract(outer, hole, fit).orThrow()
    }

    private fun withUnrelatedBoxes(target: Body, count: Int): Body {
        val others = (0 until count).flatMap { index ->
            val at = Frame(Vec3((index % ROW + 1) * SPACING, (index / ROW + 1) * SPACING, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(OTHER_SIDE, OTHER_SIDE, OTHER_SIDE), "far$index", at).orThrow().faces
        }
        return Body(target.faces + others)
    }

    private fun countedWork(): List<Long> = listOf(
        BooleanWork.runs,
        BooleanWork.pairs,
        BooleanWork.edgePairs,
        TracingWork.meetings,
        TracingWork.cells,
        TracingWork.pieces,
        TracingWork.bendSearches,
        ShellWork.fittedOffsets,
        ShellWork.foldsChecked,
    )

    private fun smoothCubicPatch(spans: Int): BSplineSurface {
        val countU = spans + 3
        val end = 20.0
        val knotsU = listOf(0.0, 0.0, 0.0, 0.0) + (1 until spans).map { it * end / spans } + listOf(end, end, end, end)
        val knotsV = listOf(0.0, 0.0, 10.0, 10.0)
        val net = (0 until countU).map { i ->
            val x = i * end / (countU - 1)
            val z = 0.2 * sin(x * 0.15)
            listOf(Vec3(x, 0.0, z), Vec3(x, 10.0, z))
        }
        return BSplineSurface(3, 1, knotsU, knotsV, net)
    }

    private fun smoothPatch(spans: Int, shiftZ: Double = 0.0, tilt: Double = 0.0): BSplineSurface {
        val countU = spans + 2
        val end = spans.toDouble()
        val knotsU = listOf(0.0, 0.0, 0.0) + (1 until spans).map { it.toDouble() } + listOf(end, end, end)
        val knotsV = listOf(0.0, 0.0, 0.0, 2.0, 2.0, 2.0)
        val net = (0 until countU).map { i ->
            val x = when (i) {
                0 -> 0.0
                countU - 1 -> end
                else -> i - 0.5
            }
            (0 until 3).map { j ->
                val y = j.toDouble()
                val z = shiftZ + tilt * x + 0.15 * sin(x * 0.7) + 0.2 * (y - 1.0) * (y - 1.0)
                Vec3(x, y, z)
            }
        }
        return BSplineSurface(2, 2, knotsU, knotsV, net)
    }

    private companion object {
        const val TARGET_SIDE = 12.0
        const val TARGET_HEIGHT = 10.0
        const val HOLE_RADIUS = 2.5
        const val WALL = 1.0
        const val OTHER_SIDE = 2.0
        const val SPACING = 20.0
        const val ROW = 32
        const val BOX_FACES = 6
        const val FEW_BOXES = 10
        const val MANY_BOXES = 1000
    }
}
