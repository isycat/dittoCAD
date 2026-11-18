package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ConicalSpiral
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.SplineCrossings
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.geometry.offsetInPlane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Any curve of a model as a B-spline: exactly where a B-spline can write it, else within a tolerance of it. */
class CurveSplinesTest {
    private val frame = Frame(Vec3(3.0, -2.0, 1.0), Vec3(0.6, 0.8, 0.0), Vec3(-0.8, 0.6, 0.0))

    private fun samples(spline: BSplineCurve) = (0..200).map { spline.point(spline.from + (spline.to - spline.from) * it / 200) }

    @Test
    fun aCirclesArcIsWrittenExactlyAndEndsWhereTheArcDoes() {
        val circle = Circle(frame, 7.0)
        val spline = circle.asSpline(0.5, 0.5 + 3.5, 1e-3)
        samples(spline).forEach { p -> assertEquals(7.0, p.distanceTo(frame.origin), 1e-12) }
        assertTrue(spline.point(spline.from).distanceTo(circle.point(0.5)) < 1e-12)
        assertTrue(spline.point(spline.to).distanceTo(circle.point(4.0)) < 1e-12)
        assertEquals(2, spline.degree)
    }

    @Test
    fun anEllipsesArcIsWrittenExactly() {
        val ellipse = Ellipse(frame, 9.0, 4.0)
        val spline = ellipse.asSpline(-1.0, 2.2, 1e-3)
        samples(spline).forEach { p ->
            val d = p - frame.origin
            val (u, v) = (d dot frame.x) / 9.0 to (d dot frame.y) / 4.0
            assertEquals(1.0, u * u + v * v, 1e-12, "on the ellipse")
        }
        assertTrue(spline.point(spline.to).distanceTo(ellipse.point(2.2)) < 1e-12)
    }

    @Test
    fun aPieceOfARationalSplineIsThatSplineExactly() {
        val whole = Circle(frame, 5.0).asSpline(0.0, 2 * PI, 1e-3)
        val piece = whole.between(1.1, 4.7)
        (0..100).map { 1.1 + 3.6 * it / 100 }.forEach { t ->
            assertTrue(piece.point(t).distanceTo(whole.point(t)) < 1e-12, "the same point at $t")
        }
        assertEquals(1.1, piece.from, 0.0)
        assertEquals(4.7, piece.to, 0.0)
    }

    @Test
    fun anOffsetInItsPlaneStandsItsDistanceOffAndEndsSquareOffItsEnds() {
        // An arc anticlockwise seen from z: its left is in towards its centre.
        val arc = Circle(Frame.WORLD, 5.0).asSpline(0.3, 2.9, 1e-3)
        val inward = arc.offsetInPlane(2.0, Vec3.Z, 1e-6)
        samples(inward).forEach { p -> assertEquals(3.0, p.length, 1e-6, "2 in from the arc") }
        assertTrue(inward.point(inward.from).distanceTo(Circle(Frame.WORLD, 3.0).point(0.3)) < 1e-12, "square off its start")
        assertTrue(inward.point(inward.to).distanceTo(Circle(Frame.WORLD, 3.0).point(2.9)) < 1e-12, "and its end")
        val outward = arc.offsetInPlane(-1.5, Vec3.Z, 1e-6)
        samples(outward).forEach { p -> assertEquals(6.5, p.length, 1e-6, "out to its right") }
    }

    @Test
    fun whereASplineCrossesALineACircleAndAnotherSplineIsFoundToTheLastBit() {
        val bulge = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
        )
        val onBulge = { p: Vec2 -> bulge.point(bulge.parameter(Vec3(p.x, p.y, 0.0))).distanceTo(Vec3(p.x, p.y, 0.0)) }
        val upright = SplineCrossings.withLine(bulge, Vec2(20.0, 0.0), Vec2(20.0, 50.0)).single()
        assertEquals(20.0, upright.x, 1e-12)
        assertTrue(onBulge(upright) < 1e-12, "on the bulge: $upright")
        val round = SplineCrossings.withCircle(bulge, Vec2(8.0, 33.0), 3.0)
        assertEquals(2, round.size, "in and out of the circle")
        round.forEach {
            assertEquals(3.0, it.distanceTo(Vec2(8.0, 33.0)), 1e-12)
            assertTrue(onBulge(it) < 1e-12)
        }
        // The bulge turned over, crossing it twice.
        val dip = bulge.copy(points = bulge.points.map { Vec3(it.x, 64.0 - it.y - 2.0, 0.0) })
        val both = SplineCrossings.of(bulge, dip)
        assertEquals(2, both.size, "$both")
        both.forEach { p ->
            assertTrue(
                onBulge(p) < 1e-10 && dip.point(dip.parameter(Vec3(p.x, p.y, 0.0))).distanceTo(Vec3(p.x, p.y, 0.0)) < 1e-10,
                "on both: $p",
            )
        }
    }

    @Test
    fun anyOtherCurveIsFittedWithinTheTolerance() {
        val spiral = ConicalSpiral(Frame.WORLD, 10.0, 1.5, 0.0, 2.0, 0.0..(4 * PI))
        val spline = spiral.asSpline(0.0, 4 * PI, 1e-4)
        // Each point of the spline within the tolerance of the spiral: its nearest point found from the nearest of a dense
        // run of them, then settled where the spiral's direction is square to the gap.
        val dense = (0..4000).map { 4 * PI * it / 4000 }
        samples(spline).forEach { p ->
            var t = dense.minBy { spiral.point(it).distanceTo(p) }
            repeat(20) {
                val (d, h) = spiral.derivative(t) to 1e-6
                val slope =
                    ((spiral.point(t + h) - p) dot spiral.derivative(t + h)) - ((spiral.point(t - h) - p) dot spiral.derivative(t - h))
                t -= ((spiral.point(t) - p) dot d) / (slope / (2 * h))
            }
            val gap = spiral.point(t).distanceTo(p)
            assertTrue(gap < 1e-4, "within the tolerance: $gap")
        }
        assertTrue(abs(spline.point(spline.to).distanceTo(spiral.point(4 * PI))) < 1e-12, "ends where it ends")
    }

    @Test
    fun aSplineRunsOnByItsEndSpansOwnPolynomialAndIsUnchangedWhereItWas() {
        // Two cubic spans: on past its end it is the second span's cubic, back past its start the first's.
        val spline = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 2.0, 2.0, 2.0),
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 2.0, 0.0), Vec3(3.0, 3.0, 0.0), Vec3(5.0, 1.0, 0.0), Vec3(6.0, -1.0, 0.0)),
        )
        val longer = spline.extendedTo(3.0).extendedTo(-0.5)
        assertEquals(-0.5, longer.from)
        assertEquals(3.0, longer.to)
        (0..40).map { 2.0 * it / 40 }.forEach { t -> assertTrue(longer.point(t).distanceTo(spline.point(t)) < 1e-12, "unchanged at $t") }
        // A cubic is fixed by its value and three derivatives at a point: the run on matches the span's own there.
        val (end, start) = spline.between(1.0, 2.0) to spline.between(0.0, 1.0)
        fun cubicAt(piece: BSplineCurve, t: Double): Vec3 {
            val s = (t - piece.from) / (piece.to - piece.from)
            val u = 1 - s
            val w = listOf(u * u * u, 3 * u * u * s, 3 * u * s * s, s * s * s)
            return piece.points.zip(w).fold(Vec3(0.0, 0.0, 0.0)) { sum, (q, b) -> sum + q * b }
        }
        listOf(2.25, 2.5, 3.0).forEach { t -> assertTrue(longer.point(t).distanceTo(cubicAt(end, t)) < 1e-9, "on past the end at $t") }
        listOf(-0.5, -0.25).forEach { t -> assertTrue(longer.point(t).distanceTo(cubicAt(start, t)) < 1e-9, "back past the start at $t") }
        assertEquals(spline, spline.extendedTo(1.5), "within it, the curve itself")
    }

    @Test
    fun aCirclesArcRunsOnRoundItsCircle() {
        val arc = Circle(frame, 7.0).asSpline(0.0, 1.0, 1e-3)
        val longer = arc.extendedTo(arc.to + (arc.to - arc.from) * 0.5)
        samples(longer).forEach { p -> assertEquals(7.0, p.distanceTo(frame.origin), 1e-9) }
        assertTrue(longer.point(longer.to).distanceTo(arc.point(arc.to)) > 1.0, "it runs on")
    }

    /**
     * A ball's centre path whose size eases by the smootherstep from 1.6 to 2.4 along a line: a cubic between its ends,
     * with their directions, meets it at its middle and strays 0.04 off it either side. Fitted, it holds within the
     * tolerance all along, as an opening's outline drawn from it must to meet the face it opens.
     */
    @Test
    fun aCurveThatEasesSymmetricallyIsFittedWithinTheToleranceAllAlong() {
        val eased = EasedSpine(Line(Vec3.ZERO, Vec3.X), Vec3(0.0, 1.0, -1.0), 0.0, Easing(1.6, 2.4, 0.0, 6.8), 0.0..6.8)
        val spline = eased.asSpline(0.0, 6.8, 1e-7)
        (0..256).map { 6.8 * it / 256 }.forEach { t ->
            assertTrue(spline.point(t).distanceTo(eased.point(t)) <= 1e-7, "within the tolerance at $t")
        }
    }
}
