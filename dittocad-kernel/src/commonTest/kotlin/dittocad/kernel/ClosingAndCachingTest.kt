package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundsClearlyMoreThan
import dittocad.kernel.construct.SweptSlabs
import dittocad.kernel.construct.meetingSteps
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BernsteinPatch
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SplineQuadricBends
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.Wanted
import dittocad.kernel.geometry.bendHeld
import dittocad.kernel.geometry.boundsAndAlong
import dittocad.kernel.geometry.crossPatch
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.highestAlong
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.keepsToOneSideOf
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.geometry.pointAndSlopes
import dittocad.kernel.geometry.projection
import dittocad.kernel.geometry.rootsOfRate
import dittocad.kernel.geometry.spans
import dittocad.kernel.geometry.splineNearestSought
import dittocad.kernel.geometry.splineQuadricBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.hasHolding
import dittocad.kernel.math.hasOverlapping
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Guards for swept slabs with non-square ends, closing poles meeting searched surfaces, offset surface evaluation
 * caching, and wanted-box pruning during B-spline parameter-space tracing.
 */
class ClosingAndCachingTest {
    @Test
    fun sweptSlabReturnsNullWhenNoEndIsSquareToTheSweep() {
        val block = filletedBlock()
        val cutLeft = box(40.0, 60.0, 60.0, Vec3(-32.0, -10.0, -10.0)).transformed(Transform.rotation(Vec3.Z, 0.4))
        val cutRight = box(40.0, 60.0, 60.0, Vec3(36.0, -10.0, -10.0)).transformed(Transform.rotation(Vec3.Z, -0.4))
        val slanted = Booleans.subtract(Booleans.subtract(block, cutLeft).orThrow(), cutRight).orThrow()
        val fillet = slanted.faces.first { it.name == FaceName("fillet") }
        assertIs<BSplineSurface>(fillet.surface)
        assertNull(SweptSlabs.moved(slanted, fillet.name, Tolerance.DEFAULT) { slanted })
    }

    @Test
    fun closingPoleMeetingRuledSurfaceTracesWithoutFailure() {
        val radius = 5.0
        val turn = 40.0 * PI / 180.0
        val apex = Vec3(3.0, -2.0, 12.0)
        val foot = apex - Vec3.Z * radius
        val rim = { angle: Double -> apex + Vec3(cos(angle), sin(angle), 0.0) * radius }
        val half = turn / 2.0
        val middle = apex + Vec3(cos(half), sin(half), 0.0) * (radius / cos(half))
        val across = listOf(1.0, cos(half), 1.0)
        val down = listOf(1.0, sqrt(0.5), 1.0)
        val patch = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, turn, turn, turn),
            listOf(listOf(rim(0.0), middle, rim(turn)), List(3) { apex }, List(3) { foot }),
            down.map { u -> across.map { v -> u * v } },
        )
        val dir = Vec3(cos(half), sin(half), 0.0)
        val perp = Vec3(-sin(half), cos(half), 0.0)
        val ruled = Ruled(Line(foot - dir * 2.0 - Vec3.Z * 2.0, perp), Line(foot + dir * 6.0 + Vec3.Z * 6.0, perp))
        val region = patch.hull.grown(1.0)
        val met = intersect(patch, ruled, Tolerance.DEFAULT, region)
        val curves = assertIs<SurfaceIntersection.Curves>(met)
        assertTrue(curves.curves.isNotEmpty(), "expected intersection curve through the closing pole")
        assertTrue(
            curves.crossings.any { it.distanceTo(foot) <= Tolerance.DEFAULT.linear },
            "expected closing pole to be recorded as a crossing",
        )
        assertTrue(
            curves.curves.any { curve ->
                val traced = curve as IntersectionCurve
                val mid = traced.point(traced.knots[traced.knots.size / 2])
                val other = traced.point(traced.knots[traced.knots.size / 3])
                abs(patch.signedDistance(mid)) <= Tolerance.DEFAULT.linear &&
                    abs(ruled.signedDistance(mid)) <= Tolerance.DEFAULT.linear &&
                    other.distanceTo(mid) > 0.0
            },
        )
    }

    @Test
    fun offsetSurfaceCachesRepeatedQueriesAndBaseFeet() {
        forgetLately()
        val base = smoothPatch(spans = 4)
        val offset = OffsetSurface(base, 1.5)
        assertSame(offset.smoothPieces, offset.smoothPieces, "smoothPieces should be cached lazily")

        val uv = Vec2(0.4, 0.5)
        val onBase = base.point(uv)
        val onOffset = offset.point(uv)
        val baseSearchesBefore = base.searches
        val foundBase = offset.parameters(onBase)
        val searchesForBasePoint = base.searches - baseSearchesBefore
        assertEquals(0L, searchesForBasePoint, "point on base should settle from movedSpread without full base search")
        assertTrue(offset.point(foundBase).distanceTo(onOffset) <= 1e-4)

        val settledUv = offset.parameters(onOffset)
        val before10 = base.searches
        val evalsBefore10 = base.evaluations
        repeat(10) {
            offset.parameters(onOffset)
            offset.point(settledUv)
            offset.normal(settledUv)
            offset.derivatives(settledUv)
            offset.signedDistance(onOffset)
        }
        val searches10 = base.searches - before10
        val evals10 = base.evaluations - evalsBefore10

        val before1000 = base.searches
        val evalsBefore1000 = base.evaluations
        repeat(1000) {
            offset.parameters(onOffset)
            offset.point(settledUv)
            offset.normal(settledUv)
            offset.derivatives(settledUv)
            offset.signedDistance(onOffset)
        }
        val searches1000 = base.searches - before1000
        val evals1000 = base.evaluations - evalsBefore1000
        assertEquals(0L, searches1000, "cached offset parameter lookups should not re-search base")
        assertEquals(0L, evals1000, "repeated evaluations at one uv should hit cache")
        assertTrue(searches10 <= 1L && evals10 >= 0L)
    }

    @Test
    fun wantedPruningSkipsOffFaceFormedSearchesRegardlessOfExtraSpans() {
        fun formedSearchesFor(spans: Int): Long {
            forgetLately()
            val surface = smoothPatch(spans)
            val formed = smoothPatch(spans = 2, shiftZ = 0.25, tilt = 0.35)
            val keep = Aabb(Vec3(-0.5, -0.5, -2.0), Vec3(1.5, 2.5, 2.0))
            val wanted = Wanted(
                key = "span0-$spans",
                holdsNone = { cell ->
                    val box = Aabb(
                        cell.centre - Vec3(cell.radius, cell.radius, cell.radius),
                        cell.centre + Vec3(cell.radius, cell.radius, cell.radius),
                    )
                    !box.overlaps(keep, 0.0)
                },
            )
            val region = Aabb(Vec3(-1.0, -1.0, -3.0), Vec3(spans + 1.0, 3.0, 3.0))
            val before = formed.searches
            val met = intersect(Meet(surface, formed, Tolerance.DEFAULT, region, past = 0.0, within = wanted.key), wanted) { true }
            assertIs<SurfaceIntersection.Curves>(met)
            return formed.searches - before
        }
        val small = formedSearchesFor(spans = 10)
        val large = formedSearchesFor(spans = 100)
        assertEquals(small, large, "formed.searches should not grow with off-face spans: small=$small large=$large")
    }

    @Test
    fun planeAndSmoothSplineIntersectOverParametersWithBoundedCells() {
        forgetLately()
        val spline = smoothPatch(spans = 4)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val before = TracingWork.cells
        val met = intersect(plane, spline, Tolerance.DEFAULT, spline.hull.grown(1.0))
        val cells = TracingWork.cells - before
        val curves = assertIs<SurfaceIntersection.Curves>(met)
        assertTrue(curves.curves.isNotEmpty())
        assertTrue(cells > 0L)
        curves.curves.forEach { curve ->
            val p = curve.point(0.5)
            assertTrue(abs(plane.signedDistance(p)) <= Tolerance.DEFAULT.linear)
            assertTrue(abs(spline.signedDistance(p)) <= Tolerance.DEFAULT.linear)
        }
    }

    @Test
    fun unfilteredMeetingIsReusedAcrossDifferentFaceKeys() {
        forgetLately()
        val first = smoothPatch(spans = 3)
        val second = smoothPatch(spans = 3, shiftZ = 0.25, tilt = 0.35)
        val region = first.hull.union(second.hull).grown(1.0)
        val beforeFirst = TracingWork.meetings
        val a = intersect(
            Meet(first, second, Tolerance.DEFAULT, region, past = 1e-7, within = "faceA"),
            Wanted("faceA", holdsNone = { false }),
        ) { true }
        val afterFirst = TracingWork.meetings
        assertEquals(1L, afterFirst - beforeFirst)
        assertIs<SurfaceIntersection.Curves>(a)

        val b = intersect(
            Meet(first, second, Tolerance.DEFAULT, region, past = 2e-7, within = "faceB"),
            Wanted("faceB", holdsNone = { false }),
        ) { true }
        assertEquals(0L, TracingWork.meetings - afterFirst, "unfiltered traced meeting should be reused across face keys")
        assertSame(a, b)
    }

    @Test
    fun offsetParametersNearAndDrawnKnotsStayConsistentAcrossEqualInstances() {
        forgetLately()
        val base = smoothPatch(spans = 4)
        val first = OffsetSurface(base, 0.5)
        val second = OffsetSurface(base.copy(), 0.5)
        assertEquals(first, second)

        val point = first.point(Vec2(1.4, 0.8))
        val settled = first.parameters(point)
        // Evict the 2-slot recent ring on first before querying parametersNear from a shifted seed.
        first.parameters(first.point(Vec2(0.2, 0.3)))
        first.parameters(first.point(Vec2(2.7, 1.5)))
        val near = first.parametersNear(point, Vec2(1.42, 0.82), 1e-2)
        assertEquals(settled, near, "parametersNear should return the exact cached foot from offsetParameters")

        val plane = Plane(Frame(point, Vec3.X, Vec3.Y))
        val region = first.hull.grown(1.0)
        val met = assertIs<SurfaceIntersection.Curves>(intersect(plane, first, Tolerance.DEFAULT, region))
        val traced = met.curves.filterIsInstance<IntersectionCurve>().first()
        val mid = traced.knots.size / 2
        val from = traced.knots[maxOf(1, mid - 2)]
        val to = traced.knots[minOf(traced.knots.lastIndex - 1, mid + 2)]
        val onFirst = traced.drawnKnots(first, from, to, 10_000)
        val onSecond = traced.drawnKnots(second, from, to, 10_000)
        assertNotNull(onFirst)
        assertTrue(onFirst.isNotEmpty())
        assertEquals(onFirst, onSecond, "drawnKnots should match for an equal OffsetSurface from a cached meeting")
    }

    @Test
    fun splineQuadricBranchesStopsPromptlyWhenDropped() {
        val spline = smoothPatch(spans = 4)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val region = spline.hull.grown(1.0)
        assertFailsWith<DroppedException> {
            splineQuadricBranches(plane, spline, region, going = { false })
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                splineQuadricBranches(plane, spline, region)
            }
        }
    }

    @Test
    fun bendHeldRejectsNonFiniteParametersWithoutLooping() {
        val spline = smoothPatch(spans = 3)
        assertNull(spline.bendHeld(Vec3.ZERO, Vec2(Double.NaN, Double.NaN)))
        assertNull(spline.bendHeld(Vec3.ZERO, Vec2(Double.POSITIVE_INFINITY, 0.5)))
    }

    @Test
    fun meetingStepsStopsOnceSettledWithinLinearTolerance() {
        val p1 = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y))
        val p2 = Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z))
        val p3 = Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.X))
        val q = meetingSteps(listOf(p1, p2, p3), Vec3(1.0, 2.0, 3.0), steps = 2)
        assertTrue(q.length <= Tolerance.DEFAULT.linear)
    }

    @Test
    fun splineQuadricBendsStopsWhenDroppedAndHoldsNoHalvesAfterQuery() {
        val spline = smoothPatch(spans = 4)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val bends = assertNotNull(SplineQuadricBends.of(plane, spline))
        val sample = spline.point(Vec2(2.0, 1.0))
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                bends.bend(sample, sample, 1e-3, 0.0)
            }
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.bends.bound(sample, 0.5)
            }
        }
        val crossingCurve = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(0.5, 0.5, -1.0), Vec3(1.5, 1.0, 0.5), Vec3(2.5, 1.5, 1.0)),
        )
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                curveSurfaceContact(crossingCurve, 0.0, 1.0, spline, Tolerance.DEFAULT)
            }
        }
        val before = TracingWork.pieces
        val bound = bends.bend(sample, sample, 1e-3, 0.0)
        assertTrue(bound >= 0.0)
        assertTrue(TracingWork.pieces > before, "expected halving during bend query")
        val afterFirst = TracingWork.pieces
        val repeatBound = bends.bend(sample, sample, 1e-3, 0.0)
        assertEquals(bound, repeatBound, "cached halves give the exact same bend bound")
        assertEquals(afterFirst, TracingWork.pieces, "repeated bend query reuses bounded split cache")
        bends.letGoOfHalves()
        assertTrue(bends.held() <= spline.spans.size, "expected no halves kept on roots, got ${bends.held()}")
    }

    @Test
    fun rootsOfRateStopsAtAdjacentDoublesAndWhenDropped() {
        val adjacent = rootsOfRate(1.0 to -1.0, 1.0.nextUp() to 1.0, bend = 1.0, rate = OfNumber { 0.0 })
        assertEquals(listOf(1.0), adjacent)
        val flat = rootsOfRate(1.0 to 1.0, 1.0.nextUp() to 1.0, bend = 4.0, rate = OfNumber { 1.0 })
        assertTrue(flat.isEmpty())
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                rootsOfRate(0.0 to -1.0, 1.0 to 1.0, bend = 1.0, rate = OfNumber { 0.0 })
            }
        }
    }

    @Test
    fun surfaceBendsAndBendHeldStopPromptlyWhenDropped() {
        val spline = smoothPatch(spans = 3)
        val sample = spline.point(Vec2(1.5, 1.0))
        val uv = Vec2(1.5, 1.0)
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.bendHeld(sample, uv)
            }
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.bends.bound(sample, 0.5)
            }
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.bends.fits(sample, 0.5) { it <= 1.0 }
            }
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.bends.clearOf(sample, 0.5)
            }
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.bends.along(listOf(Vec3.X), sample, 0.5, 1.0)
            }
        }
    }

    @Test
    fun meetingHalvedAndSettledStopPromptlyWhenDropped() {
        val a = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 4.0)
        val b = Cylinder(Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Z), 3.0)
        val meeting = Meeting(a, b)
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                meeting.projection(Vec3(3.0, 2.5, 0.0), Vec3.Z)
            }
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                meeting.trace(0.0..2.0 * PI, closed = true) { s ->
                    Vec3(3.0 * cos(s), sqrt(maxOf(0.0, 16.0 - 9.0 * cos(s) * cos(s))), 3.0 * sin(s))
                }
            }
        }
    }

    @Test
    fun planeSplineWholeAndSubRegionCacheReusesWithoutRetracing() {
        forgetLately()
        val spline = smoothPatch(spans = 6)
        val plane = Plane(Frame(Vec3(0.0, 0.0, 0.1), Vec3.X, Vec3.Y))
        val wide = Aabb(Vec3(-0.5, -0.5, -0.5), Vec3(6.5, 2.5, 0.8))
        val narrow = Aabb(Vec3(0.5, 0.1, -0.2), Vec3(4.5, 1.9, 0.5))
        val before = TracingWork.meetings
        val first = intersect(
            Meet(plane, spline, Tolerance.DEFAULT, wide, past = 0.2, within = "pairA"),
            Wanted("pairA", { false }),
        ) { true }
        assertIs<SurfaceIntersection.Curves>(first)
        assertTrue(first.curves.isNotEmpty(), "plane crosses wavy patch")
        val afterFirst = TracingWork.meetings
        assertEquals(before + 1L, afterFirst, "first trace runs once")
        val sameRegionOtherFace = intersect(
            Meet(plane, spline, Tolerance.DEFAULT, wide, past = 0.2, within = "pairB"),
            Wanted("pairB", { false }),
        ) { true }
        val subRegion = intersect(
            Meet(spline, plane, Tolerance.DEFAULT, narrow, past = 0.1, within = "pairC"),
            Wanted("pairC", { false }),
        ) { true }
        assertEquals(first, sameRegionOtherFace, "other face on same plane reuses whole trace")
        assertEquals(first, subRegion, "shrunk sub-region in either surface order reuses wider trace")
        assertEquals(afterFirst, TracingWork.meetings, "no extra trace meetings on whole or sub-region cache hit")
        assertTrue(knotsKeptLately() > 0L)
        forgetLately()
        assertEquals(0L, knotsKeptLately(), "forgetLately clears whole-region meetings too")
    }

    @Test
    fun splineOnQuadricCornerRejectAndMultiQuadricCacheHold() {
        forgetLately()
        val spline = smoothPatch(spans = 4)
        val flat = Plane(Frame(Vec3(0.0, 0.0, 0.20), Vec3.X, Vec3.Y))
        val above = Plane(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y))
        val torus = Torus(Frame(Vec3(2.0, 1.0, 0.0), Vec3.X, Vec3.Y), 3.0, 1.0)
        assertFalse(spline.liesOn(flat, Tolerance.DEFAULT), "wavy patch does not lie on crossing plane")
        assertFalse(spline.liesOn(above, Tolerance.DEFAULT), "wavy patch does not lie on distant plane")
        assertFalse(spline.liesOn(torus, Tolerance.DEFAULT), "wavy patch does not lie on torus")
        assertTrue(spline.keepsToOneSideOf(above, Tolerance.DEFAULT), "wavy patch stays below z = 2")
        assertFalse(spline.keepsToOneSideOf(flat, Tolerance.DEFAULT), "wavy patch crosses z = 0.20")
        val planarPatch = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            (0..2).map { i -> (0..2).map { j -> Vec3(i.toDouble(), j.toDouble(), 0.20) } },
        )
        assertTrue(planarPatch.liesOn(flat, Tolerance.DEFAULT), "planar B-spline still proven to lie on plane")
        val firstBends = assertNotNull(SplineQuadricBends.of(spline, flat))
        val secondBends = assertNotNull(SplineQuadricBends.of(spline, above))
        assertSame(firstBends, SplineQuadricBends.of(spline, flat), "alternating quadrics do not evict first")
        assertSame(secondBends, SplineQuadricBends.of(spline, above), "second quadric stays cached too")
        forgetLately()
    }

    @Test
    fun curveContactHullRejectAndCacheMatchUnscoped() {
        forgetLately()
        val spline = smoothPatch(spans = 4)
        val offset = OffsetSurface(spline, 0.25)
        val distant = Circle(Frame(Vec3(2.0, 1.0, 5.0), Vec3.X, Vec3.Y), 1.0)
        val beforeDistant = CurveContactWork.distances
        assertEquals(emptyList(), curveSurfaceContact(distant, 0.0, PI, spline, Tolerance.DEFAULT).parameters)
        assertEquals(emptyList(), curveSurfaceContact(distant, 0.0, PI, offset, Tolerance.DEFAULT).parameters)
        assertEquals(beforeDistant, CurveContactWork.distances, "curves clear of hull ask zero distances")
        val crossing = Circle(Frame(Vec3(2.0, 1.0, 0.0), Vec3.X, Vec3.Z), 1.5)
        val hit = curveSurfaceContact(crossing, 0.0, 2.0 * PI, spline, Tolerance.DEFAULT)
        assertTrue(hit.parameters.isNotEmpty(), "crossing circle finds contacts on spline")
        val beforeCached = CurveContactWork.distances
        val cached = curveSurfaceContact(crossing, 0.0, 2.0 * PI, spline, Tolerance.DEFAULT)
        assertEquals(hit, cached, "cached contact is identical")
        assertEquals(beforeCached, CurveContactWork.distances, "cache hit asks zero distances")
        forgetLately()
    }

    @Test
    fun spanPatchFirstOrderMatchesDerivativesAndClosedLoopExtremesScopeToSpan() {
        forgetLately()
        val spline = smoothPatch(spans = 6)
        val patch = spline.spans[2]
        val u = (patch.span.fromU + patch.span.toU) * 0.37
        val v = (patch.span.fromV + patch.span.toV) * 0.63
        val full = patch.derivatives(u, v)
        val firstOrder = patch.pointAndSlopes(u, v)
        assertTrue(firstOrder.point.distanceTo(full[0][0]) <= 1e-12, "point matches derivatives")
        assertTrue(firstOrder.du.distanceTo(full[1][0]) <= 1e-12, "du matches derivatives")
        assertTrue(firstOrder.dv.distanceTo(full[0][1]) <= 1e-12, "dv matches derivatives")
        val cylinder = Cylinder(Frame(Vec3(3.0, 1.0, -1.0), Vec3.X, Vec3.Y), 0.75)
        val region = Aabb(Vec3(1.5, -0.5, -1.0), Vec3(4.5, 2.5, 1.0))
        val met = assertIs<SurfaceIntersection.Curves>(intersect(cylinder, spline, Tolerance.DEFAULT, region))
        val curve = assertIs<IntersectionCurve>(met.curves.single())
        val period = assertNotNull(curve.period)
        val shortEnd = period * 0.15
        val axis = Vec3(0.3, 0.7, 0.6).normalized()
        val scoped = curve.extremes(axis, 0.0, shortEnd)
        val whole = curve.extremes(axis).filter { it > 0.0 && it < shortEnd }
        assertEquals(whole.size, scoped.size, "scoped closed extremes count matches full loop")
        scoped.zip(whole).forEach { (a, b) -> assertTrue(abs(a - b) <= 1e-9, "scoped extreme $a matches $b") }
        assertTrue(curveSurfaceContact(curve, 0.0, shortEnd, curve.first, Tolerance.DEFAULT).liesOnSurface)
        assertTrue(curveSurfaceContact(curve, 0.0, shortEnd, curve.second, Tolerance.DEFAULT).liesOnSurface)
        forgetLately()
    }

    @Test
    fun coverSkipsDistantOffsetSpansAndBsplineNearestCacheReuses() {
        forgetLately()
        val small = smoothPatch(spans = 6)
        val large = smoothPatch(spans = 24)
        val region = Aabb(Vec3(0.2, 0.2, -0.8), Vec3(2.2, 1.8, 1.2))
        val smallOffset = OffsetSurface(small, 0.15)
        val largeOffset = OffsetSurface(large, 0.15)
        val cross = OffsetSurface(smoothPatch(spans = 6, shiftZ = 0.35, tilt = -0.1), -0.1)
        val beforeSmall = TracingWork.cells
        val metSmall = assertIs<SurfaceIntersection.Curves>(intersect(smallOffset, cross, Tolerance.DEFAULT, region))
        val cellsSmall = TracingWork.cells - beforeSmall
        forgetLately()
        val beforeLarge = TracingWork.cells
        val metLarge = assertIs<SurfaceIntersection.Curves>(intersect(largeOffset, cross, Tolerance.DEFAULT, region))
        val cellsLarge = TracingWork.cells - beforeLarge
        assertTrue(metSmall.curves.isNotEmpty() && metLarge.curves.isNotEmpty())
        assertTrue(cellsLarge <= cellsSmall * 2L, "distant spans do not multiply Cover cells ($cellsLarge vs $cellsSmall)")
        val queries = (1..8).map { k -> Vec3(0.4 * k, 0.2 * k, 0.5) }
        queries.forEach { large.parameters(it) }
        val beforeRepeat = large.searches
        queries.forEach { large.parameters(it) }
        assertEquals(beforeRepeat, large.searches, "per-thread nearest cache avoids re-searching repeated spline points")
        forgetLately()
    }

    @Test
    fun highestAlongStopsWhenDroppedAndMatchesDirectMaximum() {
        val spline = smoothPatch(spans = 4)
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) {
                spline.highestAlong(Vec3.Z, Tolerance.DEFAULT.linear)
            }
        }
        val peak = spline.highestAlong(Vec3.Z, Tolerance.DEFAULT.linear)
        val gridMax = (0..40).maxOf { i -> (0..20).maxOf { j -> spline.point(Vec2(i * 0.1, j * 0.1)).z } }
        assertTrue(peak.z + Tolerance.DEFAULT.linear >= gridMax, "peak ${peak.z} below sampled max $gridMax")
        assertTrue(peak.z <= spline.hull.maxZ + Tolerance.DEFAULT.linear)
    }

    @Test
    fun aRimLevelAllRoundIsFoundLowestWithoutHalving() {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = (0..2).map { x -> (0..2).map { y -> Vec3(x.toDouble(), y.toDouble(), if (x == 1 && y == 1) 5.0 else 1.0) } }
        var halvings = 0
        whileStillWanted({ ++halvings < 100 }) {
            val lowest = BSplineSurface(2, 2, knots, knots, net).highestAlong(-Vec3.Z, Tolerance.DEFAULT.linear)
            assertEquals(1.0, lowest.z)
        }
        assertEquals(0, halvings)
    }

    @Test
    fun boxTreePredicatesAndBernsteinAndSpanBoundsMatchExactReference() {
        val boxes = (0 until 24).map { i -> Aabb(Vec3(i * 2.0, 0.0, 0.0), Vec3(i * 2.0 + 1.0, 1.0, 1.0)) }
        val tree = BoxTree(boxes)
        val inside = Vec3(10.5, 0.5, 0.5)
        val outside = Vec3(11.5, 0.5, 0.5)
        assertEquals(tree.holding(inside, 0.0).isNotEmpty(), tree.hasHolding(inside, 0.0))
        assertEquals(tree.holding(outside, 0.0).isNotEmpty(), tree.hasHolding(outside, 0.0))
        assertEquals(tree.holding(outside, 0.6).isNotEmpty(), tree.hasHolding(outside, 0.6))
        val probeHit = Aabb(Vec3(19.8, -0.1, 0.0), Vec3(20.2, 0.2, 0.5))
        val probeMiss = Aabb(Vec3(19.2, 0.0, 0.0), Vec3(19.8, 1.0, 1.0))
        assertEquals(tree.overlapping(probeHit, 0.0).isNotEmpty(), tree.hasOverlapping(probeHit, 0.0))
        assertEquals(tree.overlapping(probeMiss, 0.0).isNotEmpty(), tree.hasOverlapping(probeMiss, 0.0))
        assertEquals(5, tree.nearestByGap(inside) { i, _ -> boxes[i].center.distanceTo(inside) })

        val a = BernsteinPatch(2, 2, 3, DoubleArray(27) { idx -> sin(idx * 0.7 + 1.0) })
        val b = BernsteinPatch(2, 2, 3, DoubleArray(27) { idx -> cos(idx * 0.5 + 0.3) })
        val fusedCross = a.crossPatch(b)
        val refCross = listOf(a.crossPart(1, b, 2), a.crossPart(2, b, 0), a.crossPart(0, b, 1))
        for (c in 0 until 3) {
            for (k in refCross[c].c.indices) {
                assertTrue(abs(fusedCross.c[k * 3 + c] - refCross[c].c[k]) <= 1e-14, "crossPatch[$c][$k] mismatch")
            }
        }
        val dotOut = DoubleArray(49)
        val dotSize = a.dotInto(b, dotOut)
        val refDot = a.dot(b)
        assertEquals(refDot.c.size, dotSize)
        for (k in 0 until dotSize) assertTrue(abs(dotOut[k] - refDot.c[k]) <= 1e-14, "dotInto[$k] mismatch")

        val spline = smoothPatch(spans = 3)
        val patch = spline.spans.first()
        val normal = spline.normal(Vec2(patch.span.middleU, patch.span.middleV))
        val (bothAll, bothAlong) = patch.boundsAndAlong(3, normal)
        val refAll = patch.bounds(3)
        val refAlong = patch.bounds(3, normal)
        for (i in 0..3) {
            for (j in 0..3 - i) {
                assertEquals(refAll.of(i, j), bothAll.of(i, j), "boundsAll($i,$j) mismatch")
                assertEquals(refAlong.of(i, j), bothAlong.of(i, j), "boundsAlong($i,$j) mismatch")
            }
        }
    }

    @Test
    fun bsplineCurveNearestCacheAndWeightedNetDegreesMatch() {
        forgetLately()
        val curve = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 3.0, 3.0, 3.0),
            (0..5).map { i -> Vec3(i.toDouble(), sin(i * 0.6), 0.2 * i) },
        )
        val queryPoints = (1..6).map { k -> curve.point(k * 0.45) + Vec3(0.0, 0.05, -0.03) }
        val firstPass = queryPoints.map(curve::parameter)
        val soughtAfterFirst = splineNearestSought
        val secondPass = queryPoints.map(curve::parameter)
        assertEquals(firstPass, secondPass)
        assertEquals(soughtAfterFirst, splineNearestSought, "per-thread curve nearest cache avoids re-searching")
        forgetLately()

        for (degV in 1..3) {
            val countV = degV + 2
            val knotsV = List(degV + 1) { 0.0 } + listOf(1.0) + List(degV + 1) { 2.0 }
            val knotsU = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 2.0, 2.0, 2.0)
            val net = (0..4).map { i -> (0 until countV).map { j -> Vec3(i * 1.1, j * 0.9, 0.2 * sin(i + j * 0.7)) } }
            val unweighted = BSplineSurface(3, degV, knotsU, knotsV, net)
            val unitWeighted = BSplineSurface(3, degV, knotsU, knotsV, net, net.map { row -> List(row.size) { 1.0 } })
            for (u in listOf(0.25, 1.0, 1.75)) {
                for (v in listOf(0.3, 1.0, 1.6)) {
                    val uv = Vec2(u, v)
                    assertTrue(unweighted.point(uv).distanceTo(unitWeighted.point(uv)) <= 1e-12)
                    val (du1, dv1) = unweighted.derivatives(uv)
                    val (du2, dv2) = unitWeighted.derivatives(uv)
                    assertTrue(du1.distanceTo(du2) <= 1e-12 && dv1.distanceTo(dv2) <= 1e-12)
                    val c1 = unweighted.curved(uv)
                    val c2 = unitWeighted.curved(uv)
                    assertTrue(
                        c1.duu.distanceTo(c2.duu) <= 1e-11 &&
                            c1.duv.distanceTo(c2.duv) <= 1e-11 &&
                            c1.dvv.distanceTo(c2.dvv) <= 1e-11,
                    )
                }
            }
        }
    }

    @Test
    fun tiltedSpanAlongAndPlaneBoundsAndDistantLocateMatch() {
        val b = box(10.0, 8.0, 6.0, name = "b")
        val c = cylinder(3.0, 10.0, name = "c").transformed(Transform.translation(Vec3(5.0, 4.0, -2.0)))
        val cut = Booleans.subtract(b, c, Tolerance.DEFAULT).orThrow()
        assertTrue(BodyCheck.findings(cut, Tolerance.DEFAULT).isEmpty())
        val tilted = Vec3(0.6, 0.5, 0.6244997998398398).normalized()
        cut.faces.forEach { face ->
            if (face.surface is Plane) assertTrue(face.boundsClearlyMoreThan(0.0), "plane ${face.name} bounds positive area")
            val span = face.spanAlong(tilted)
            if (span != null) {
                face.edges.forEach { edge ->
                    val mid = edge.midpoint dot tilted
                    assertTrue(mid in (span.start - 1e-5)..(span.endInclusive + 1e-5))
                }
            }
        }
        val farPoint = Vec3(500.0, 500.0, 500.0)
        val spline = smoothPatch(spans = 6)
        val splineFace = box(1.0, 1.0, 1.0).faces.first()
        assertEquals(Containment.OUTSIDE, splineFace.locate(farPoint, Tolerance.DEFAULT))
        val beforeSearches = spline.searches
        assertNull(spline.parametersWithin(farPoint, Tolerance.DEFAULT.linear * 1000.0))
        assertEquals(beforeSearches, spline.searches, "distant point skips full spline nearest search")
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
}
