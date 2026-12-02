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
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.splineQuadricBranches
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SPANS = 4
private const val SIDE = 8.0

/**
 * Where a B-spline meets a plane or a cylinder is traced in the spline's parameters, from its implicit value along the
 * spline: the same branches as covering the region in cells and walking them, every knot on both surfaces, and no cell
 * of space covered.
 */
class SplineQuadricTraceTest {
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
