package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.HalvesHeld
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.PAST_BORDER
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.RegionTraces
import dittocad.kernel.geometry.SpanPatchWork
import dittocad.kernel.geometry.SplineQuadricBends
import dittocad.kernel.geometry.SplineQuadricWork
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.splineQuadricBranches
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SPANS = 4
private const val SIDE = 8.0
private const val TWISTED_SPANS = 6
private const val TWIST_A_POINT = 2.0
private const val TWISTED_LEAN = 1.5

/**
 * Where a B-spline meets a plane or a cylinder is traced in the spline's parameters, from its implicit value along the
 * spline: the same branches as covering the region in cells and walking them, every knot on both surfaces, and no cell
 * of space covered.
 */
class SplineQuadricTraceTest {
    @Test
    fun aLongRulingIsTracedIndependentlyOfHowSharplyTheSheetBendsAcrossIt() {
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val v = listOf(0.0, 0.0, 1.0, 1.0)
        val box = Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, 1.0, 1.0))
        val plane = Plane(Frame.WORLD)
        fun work(length: Double, scale: Double): Pair<Long, Long> {
            val w = 1.0 / scale
            // The sheet has z = x + x² / (4w), so only the straight line x = 0 lies in the plane.
            val net = listOf(-w to (-w * 3 / 4), 0.0 to (-w / 4), w to (w * 5 / 4)).map { (x, z) ->
                listOf(-length, length).map { y -> Vec3(x, y, z) }
            }
            val sheet = BSplineSurface(2, 1, u, v, net)
            val before = SplineQuadricWork.knots
            val pieces = TracingWork.pieces
            val curves = assertNotNull(splineQuadricBranches(sheet, plane, box)).curves
            val points = (curves.single() as IntersectionCurve).trace.points
            assertTrue(points.minOf { it.y } <= box.min.y && points.maxOf { it.y } >= box.max.y)
            assertTrue(points.all { abs(it.x) + abs(it.z) <= Tolerance.DEFAULT.linear })
            return (SplineQuadricWork.knots - before) to (TracingWork.pieces - pieces)
        }
        val count = work(10.0, 10.0)
        assertTrue(count.first > 0 && count.second > 0)
        assertEquals(count, work(10.0, 1000.0))
        assertEquals(count, work(1000.0, 10.0))
        assertEquals(count, work(1000.0, 1000.0))
    }

    @Test
    fun aNearTangentRootIsIsolatedAcrossTheShortSide() {
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val v = listOf(0.0, 0.0, 1.0, 1.0)
        val box = Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, 1.0, 1.0))
        val root = 1.0 / 3000
        fun work(length: Double): Long {
            val net = listOf(0.0 to 0.0, 0.5 to 0.0, 1.0 to 1.0).map { (x, height) ->
                listOf(-length, length).map { y -> Vec3(x, y, height - root * root) }
            }
            val sheet = BSplineSurface(2, 1, u, v, net)
            val pieces = TracingWork.pieces
            val curves = assertNotNull(splineQuadricBranches(sheet, Plane(Frame.WORLD), box)).curves
            val points = (curves.single() as IntersectionCurve).trace.points
            assertTrue(points.minOf { it.y } <= box.min.y && points.maxOf { it.y } >= box.max.y)
            assertTrue(points.all { abs(it.x - root) + abs(it.z) <= Tolerance.DEFAULT.linear })
            return TracingWork.pieces - pieces
        }
        val count = work(10.0)
        assertTrue(count > 0)
        assertEquals(count, work(1000.0))
    }

    @Test
    fun aLongSheetTracesOnlyWhereItsControlHullCanMeetTheBox() {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val plane = Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y))
        val box = Aabb(Vec3(-1.0, -1.0, -1.0), Vec3(1.0, 1.0, 1.0))
        val counts = listOf(10.0, 1000.0, 1073741824.0).map { length ->
            val net = listOf(-length, length).map { x -> listOf(-4.0, 4.0).map { y -> Vec3(x, y, 0.0) } }
            val strip = BSplineSurface(1, 1, knots, knots, net)
            val before = SplineQuadricWork.knots
            val curves = assertNotNull(splineQuadricBranches(strip, plane, box)).curves
            val points = (curves.single() as IntersectionCurve).trace.points
            assertTrue(points.minOf { it.x } <= box.min.x && points.maxOf { it.x } >= box.max.x)
            assertTrue(points.all { it.y == 0.0 && it.z == 0.0 })
            SplineQuadricWork.knots - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(1, counts.distinct().size)
    }

    /** A wavy sheet of [SPANS] by [SPANS] cubic spans over a square [SIDE] wide, rising and falling by a unit. */
    private val sheet = BSplineSurface(
        3,
        3,
        knots(),
        knots(),
        (0 until SPANS + 3).map { i ->
            (0 until SPANS + 3).map { j ->
                val (x, y) = i * SIDE / (SPANS + 2) to j * SIDE / (SPANS + 2)
                Vec3(x, y, sin(x) * 0.8 + sin(y * 0.7) * 0.5)
            }
        },
    )

    private fun knots() = List(4) { 0.0 } + (1 until SPANS).map(Int::toDouble) + List(4) { SPANS.toDouble() }

    private val region = Aabb(Vec3(-1.0, -1.0, -3.0), Vec3(SIDE + 1, SIDE + 1, 3.0))

    /** A region well within the sheet's border, as where faces on the sheet meet a quadric clear of its sides. */
    private val within = Aabb(Vec3(SIDE / 4, SIDE / 4, -3.0), Vec3(SIDE * 3 / 4, SIDE * 3 / 4, 3.0))

    /**
     * Every knot of [curves] in [box] lies on both surfaces, and on one of [others], as near as the two's traces keep to
     * it, where both follow it: past a border, each follows a curve as far as the margin and one knot or step more.
     */
    private fun sameBranches(curves: List<IntersectionCurve>, others: List<IntersectionCurve>, a: Surface, b: Surface, box: Aabb) {
        assertEquals(others.size, curves.size, "as many branches")
        curves.forEach { curve ->
            curve.trace.points.forEach { p ->
                // Each branch is cut a knot past where it leaves the box, the two not at the same knot.
                if (box.contains(p, 0.0)) {
                    assertTrue(abs(a.signedDistance(p)) <= Tolerance.DEFAULT.linear, "$p on the first")
                    assertTrue(abs(b.signedDistance(p)) <= Tolerance.DEFAULT.linear, "$p on the second")
                    assertTrue(
                        listOf(a, b).any { it.beyond(p) > box.size.length * PAST_BORDER } ||
                            others.any {
                                it.trace.passes(p, it.errorBound + curve.errorBound + Tolerance.DEFAULT.linear)
                            },
                        "$p on a branch walked",
                    )
                }
            }
        }
    }

    private fun matches(quadric: Surface, box: Aabb = region) {
        val walked = tracedBranches(sheet, quadric, box).curves.filterIsInstance<IntersectionCurve>()
        val covered = RegionTraces.covered
        val found = assertNotNull(splineQuadricBranches(sheet, quadric, box), "traced in the spline's parameters")
        assertEquals(covered, RegionTraces.covered, "no region covered in cells")
        assertTrue(walked.isNotEmpty())
        sameBranches(found.curves.filterIsInstance<IntersectionCurve>(), walked, sheet, quadric, box)
    }

    @Test
    fun aCylinderAcrossTheSheetMeetsItInTheBranchesAWalkFinds() = matches(Cylinder(Frame(Vec3(4.0, 4.0, 0.0), Vec3.Y, Vec3.Z), 1.5), within)

    @Test
    fun aCylinderStandingThroughTheSheetMeetsItInOneLoop() = matches(Cylinder(Frame(Vec3(3.0, 5.0, 0.0), Vec3.X, Vec3.Y), 1.5))

    /** A cone's form is nought on both its nappes: only where the sheet meets its own is a curve. */
    @Test
    fun aConeThroughTheSheetMeetsItOnItsOwnNappeOnly() = matches(Cone(Frame(Vec3(4.0, 4.0, 0.0), Vec3.X, Vec3.Y), 1.0, 1.0))

    /** A torus's implicit value is of the fourth degree: the same curves from its Bernstein coefficients, multiplied out. */
    @Test
    fun aTorusLyingUnderTheSheetMeetsItInTheBranchesAWalkFinds() =
        matches(Torus(Frame(Vec3(4.0, 4.0, -1.0), Vec3.X, Vec3.Y), 2.5, 1.0), within)

    @Test
    fun aTiltedPlaneMeetsTheSheetInTheBranchesAWalkFinds() = matches(Plane(Frame.fromZ(Vec3(4.0, 4.0, 0.2), Vec3(0.2, -0.1, 1.0))), within)

    /**
     * Where the curve runs on past the sheet's border, along its slope carried on, it is traced on out there in the
     * strips of that slope, polynomial as the spans are: the branches a walk in space follows out there.
     */
    @Test
    fun aPlaneAcrossTheSheetsBorderMeetsItPastTheBorderAsAWalkFinds() =
        matches(Plane(Frame.fromZ(Vec3(4.0, 4.0, 0.2), Vec3(0.2, -0.1, 1.0))))

    /** A cylinder whose wall runs across the sheet's corner meets it there and on past both its borders, as a walk finds. */
    @Test
    fun aCylinderAcrossTheSheetsCornerMeetsItPastBothBorders() = matches(Cylinder(Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y), 1.5))

    /**
     * A ruled strip whose lines lean along its border and turn about it, two radians a control point: the way out past
     * the border runs slowly in places, though it never stops, and the Bernstein coefficients of its speed fall below
     * nought there. Its strips are made all the same, the least speed proven by halving, and a cylinder lying across the
     * border is traced in the spline's parameters, through every point a walk finds. Such a rim was left to be followed by the bends
     * of the spline's pieces, thousands of them a meeting (a cup's cone face moved out, meeting six B-spline rounds).
     */
    @Test
    fun aCylinderPastABorderTheWayOutRunsSlowlyAlongIsTracedInTheStrips() {
        val low = (0 until TWISTED_SPANS + 3).map { i -> Vec3(i * 2.0, sin(i * 0.7) * 1.5, 0.0) }
        val high = low.mapIndexed { i, at ->
            at + Vec3(TWISTED_LEAN * cos(i * 0.9), sin(i * TWIST_A_POINT) * 2.0, cos(i * TWIST_A_POINT) * 2.0)
        }
        val strip = BSplineSurface(
            1,
            3,
            listOf(0.0, 0.0, 1.0, 1.0),
            List(4) { 0.0 } + (1 until TWISTED_SPANS).map(Int::toDouble) + List(4) { TWISTED_SPANS.toDouble() },
            listOf(low, high),
        )
        val on = Vec2(1.0, 2.5)
        val pin = Cylinder(Frame.fromZ(strip.point(on) + strip.normal(on) * 1.2, strip.derivatives(on).first.normalized()), 1.5)
        val box = Aabb(strip.box.min - Vec3(3.0, 3.0, 3.0), strip.box.max + Vec3(3.0, 3.0, 3.0))
        val walked = tracedBranches(strip, pin, box).curves.filterIsInstance<IntersectionCurve>()
        val found = assertNotNull(splineQuadricBranches(strip, pin, box), "traced in the spline's parameters").curves
            .filterIsInstance<IntersectionCurve>()
        // The walk breaks one branch in two where it passes the strip's far border; the trace follows it through.
        assertEquals(walked.size - 1, found.size, "the walk's branches, the broken one whole")
        found.flatMap { it.trace.points }.forEach { p ->
            assertTrue(abs(strip.signedDistance(p)) <= Tolerance.DEFAULT.linear, "$p on the strip")
            assertTrue(abs(pin.signedDistance(p)) <= Tolerance.DEFAULT.linear, "$p on the cylinder")
        }
        walked.flatMap { it.trace.points }.filter { box.contains(it, 0.0) }.forEach { p ->
            val margin = walked.maxOf { it.errorBound } + found.maxOf { it.errorBound } + Tolerance.DEFAULT.linear
            // Each follows a curve past the border as far as the margin and one knot or step more, not to the same knot.
            val pastMargin = strip.beyond(p) > box.size.length * PAST_BORDER
            assertTrue(pastMargin || found.any { it.trace.passes(p, margin) }, "$p walked lies on a branch traced")
        }
    }

    /**
     * One cubic span split in two at its middle, the halves given knot spans one and two units long: the same surface, its
     * tangent kept across the knot but its rates along the border halved there. Each strip past the border reaches as
     * far as curves are followed at its slowest, so the second half's reaches a quarter as far out in its parameter, and a
     * curve leaving the first half's strip further out than that finds no strip beside it. It ends there, as far out as
     * curves are followed, and the cylinder lying across the border is traced in the spline's parameters, as a walk finds
     * it. Such an end was taken for one that meets nothing, and the meeting was followed by the bends of the spline's
     * pieces instead, thousands of them (a cup's cone face moved out, meeting six B-spline rounds).
     */
    @Test
    fun aCylinderPastABorderWhoseRatesChangeAtAKnotIsTracedInTheStrips() {
        val low = halved(listOf(Vec3(0.0, 0.0, 0.0), Vec3(3.0, 2.0, 0.0), Vec3(6.0, -2.0, 0.5), Vec3(9.0, 0.0, 0.0)))
        val high = halved(listOf(Vec3(0.5, 0.0, 2.0), Vec3(3.0, 0.5, 2.5), Vec3(6.5, -0.5, 1.5), Vec3(9.0, 1.0, 2.0)))
        val split = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), List(4) { 0.0 } + List(3) { 1.0 } + List(4) { 3.0 }, listOf(low, high))
        val on = Vec2(1.0, 1.0)
        val pin = Cylinder(Frame.fromZ(split.point(on) + split.derivatives(on).first.normalized() * 0.35, split.normal(on)), 0.5)
        val box = Aabb(split.box.min - Vec3(3.0, 3.0, 3.0), split.box.max + Vec3(3.0, 3.0, 3.0))
        val walked = tracedBranches(split, pin, box).curves.filterIsInstance<IntersectionCurve>()
        val found = assertNotNull(splineQuadricBranches(split, pin, box), "traced in the spline's parameters").curves
        assertTrue(walked.isNotEmpty())
        sameBranches(found.filterIsInstance<IntersectionCurve>(), walked, split, pin, box)
    }

    /** The control points of a cubic Bézier's two halves, de Casteljau's, the middle one shared. */
    private fun halved(points: List<Vec3>): List<Vec3> {
        val (a, b, c, d) = points
        val (ab, bc, cd) = Triple((a + b) * 0.5, (b + c) * 0.5, (c + d) * 0.5)
        val (abc, bcd) = (ab + bc) * 0.5 to (bc + cd) * 0.5
        return listOf(a, ab, abc, (abc + bcd) * 0.5, bcd, cd, d)
    }

    /**
     * A bore written as a B-spline closed round its circle, a pin through it square to its axis, clear of its rims: a
     * loop where the pin comes out on each side, the one on the side the bore's seam is on across it, where the
     * spline's parameters turn round.
     */
    @Test
    fun aPinThroughABoreClosedRoundMeetsItAcrossTheSeam() {
        val radius = 5.0
        val height = 12.0
        val w = sqrt(0.5)
        val around =
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val bore = BSplineSurface(
            2,
            1,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0),
            listOf(0.0, 0.0, height, height),
            around.map { (x, y) -> listOf(Vec3(x * radius, y * radius, 0.0), Vec3(x * radius, y * radius, height)) },
            around.indices.map { if (it % 2 == 0) listOf(1.0, 1.0) else listOf(w, w) },
        )
        val pin = Cylinder(Frame(Vec3(0.0, 0.0, height / 2), Vec3.Y, Vec3.Z), height / 6)
        val box = Aabb(Vec3(-radius - 1, -radius - 1, -1.0), Vec3(radius + 1, radius + 1, height + 1))
        val walked = tracedBranches(pin, bore, box).curves.filterIsInstance<IntersectionCurve>()
        val found = assertNotNull(splineQuadricBranches(pin, bore, box), "traced in the spline's parameters").curves
        assertEquals(2, walked.size)
        assertTrue(
            found.filterIsInstance<IntersectionCurve>().any { curve ->
                curve.trace.points.any {
                    it.x > radius - 0.1 &&
                        abs(it.y) < 0.1
                }
            },
            "a curve across the seam",
        )
        sameBranches(found.filterIsInstance<IntersectionCurve>(), walked, pin, bore, box)
    }

    @Test
    fun aLaterTangencyLeavesNoDenseArcToDiscard() {
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 2.0)
        val v = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        // The first span crosses z = 0 on x + y² + 1/4 = 0. The next touches it at (1/2, 0, 0).
        val net = listOf(-0.75, -0.25, 0.25, -0.25, 0.25).mapIndexed { i, z ->
            listOf(-1.0, 0.0, 1.0).map { y -> Vec3((i - 2) / 2.0, y, z + if (y == 0.0) -1.0 else 1.0) }
        }
        for (size in listOf(10.0, 1000.0)) {
            val spline = BSplineSurface(2, 2, u, v, net)
            val bounds = Aabb(Vec3(-size, -size, -size), Vec3(size, size, size))
            val before = SplineQuadricWork.knots
            assertNull(splineQuadricBranches(spline, Plane(Frame.WORLD), bounds, 0.0))
            assertEquals(0L, SplineQuadricWork.knots - before)
        }
    }

    /** A plane resting on the sheet's crest, touching it at a point, is left to the search in space, which tells touching. */
    @Test
    fun aPlaneTouchingTheSheetIsLeftToTheSearchInSpace() {
        val flat = BSplineSurface(
            2,
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            (0..2).map { i -> (0..2).map { j -> Vec3(i * 2.0, j * 2.0, if (i == 1 && j == 1) 2.0 else 0.0) } },
        )
        assertNull(splineQuadricBranches(flat, Plane(Frame.fromZ(Vec3(2.0, 2.0, 0.5), Vec3.Z)), region))
    }

    /**
     * A trace, in the spline's parameters or walked in space, halves the pieces it reads for itself and keeps none of the
     * halves once done, a piece a span held between traces; and the spline's spans are made into patches once, for its
     * bends and for every quadric it meets alike.
     */
    @Test
    fun aTraceHoldsAPieceASpanOnceDoneAndTheSpansAreMadeOnce() {
        val made = SpanPatchWork.made
        val pieces = TracingWork.pieces
        val pin = Cylinder(Frame(Vec3(4.0, 4.0, 0.0), Vec3.Y, Vec3.Z), 1.5)
        assertNotNull(splineQuadricBranches(sheet, pin, within))
        val bends = assertNotNull(SplineQuadricBends.of(sheet, pin))
        assertTrue(TracingWork.pieces - pieces > bends.held(), "halved while tracing")
        assertTrue(bends.held() <= SPANS * SPANS, "a piece a span held, ${bends.held()}")
        tracedBranches(sheet, pin, within)
        assertTrue(bends.held() <= SPANS * SPANS, "a piece a span held once walked, ${bends.held()}")
        assertNotNull(sheet.bends)
        assertNotNull(splineQuadricBranches(sheet, Plane(Frame.fromZ(Vec3(4.0, 4.0, 0.2), Vec3.Z)), within))
        assertEquals(1L, SpanPatchWork.made - made, "the spans made into patches once")
    }

    /**
     * A piece's halves are let go once the piece is settled, its arcs found: one trace held every piece it halved until
     * it ended, 350 MB of them in one pair of the RC buggy's front suspension's collision search. Held at once, now, are
     * the halves along the one way down being settled, two a level.
     */
    @Test
    fun aTraceHoldsOnlyTheHalvesItIsSettling() {
        val pin = Cylinder(Frame(Vec3(3.0, 5.0, 0.0), Vec3.X, Vec3.Y), 1.5)
        SplineQuadricBends.of(sheet, pin)?.letGoOfHalves()
        HalvesHeld.fromNow()
        val pieces = TracingWork.pieces
        assertNotNull(splineQuadricBranches(sheet, pin, region))
        val halved = TracingWork.pieces - pieces
        assertTrue(HalvesHeld.most < halved / SPANS, "${HalvesHeld.most} of $halved halves held at once")
    }
}
