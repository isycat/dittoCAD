package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.splineOf
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Split and Extend tools, the trim tool's other ways: a split parts a curve in two at a point, keeping its very
 * shape; an extend lengthens a curve from its end nearer the click on along its line, its circle or its edge's shape,
 * to exactly where the next curve crosses that way, held there; where it cannot, it says why and what to do instead.
 */
class SplitExtendTest {
    private val bulge = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
    )
    private val part = Session(Part(), "plate")

    private fun sketch() = checkNotNull(part.view.sketch.feature)

    private fun definition() = (part.part.feature(sketch()).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch())

    /**
     * The bulge from (40, 30) to (0, 30); an upright line at x = 5 from y = 10 to 20, short of it; an arc round (30, 10)
     * of radius 5 from its right to its top, short of an upright line at x = 27 from y = 5 to 25; a line from (20, 20)
     * to (45, 20); a circle round (8, 10) of radius 3.
     */
    private fun drawn() {
        part.newSketch()
        part.editSketch(sketch()) { empty ->
            val (withStart, start) = empty.addingPoint(40.0, 30.0)
            val (withEnd, end) = withStart.addingPoint(0.0, 30.0)
            val (withSpline, _) = withEnd.addingCurve { splineOf(it, start, end, bulge) }
            val (withLow, low) = withSpline.addingPoint(5.0, 10.0)
            val (withHigh, high) = withLow.addingPoint(5.0, 20.0)
            val (withUpright, _) = withHigh.addingCurve { SketchCurve.Line(it, low, high) }
            val (withCentre, centre) = withUpright.addingPoint(30.0, 10.0)
            val (withRight, right) = withCentre.addingPoint(35.0, 10.0)
            val (withTop, top) = withRight.addingPoint(30.0, 15.0)
            val (withArc, _) = withTop.addingCurve { SketchCurve.Arc(it, centre, right, top, 5.0) }
            val (withLeft, left) = withArc.addingPoint(20.0, 20.0)
            val (withFar, far) = withLeft.addingPoint(45.0, 20.0)
            val (withLine, _) = withFar.addingCurve { SketchCurve.Line(it, left, far) }
            val (withFoot, foot) = withLine.addingPoint(27.0, 5.0)
            val (withHead, head) = withFoot.addingPoint(27.0, 25.0)
            val (withPost, _) = withHead.addingCurve { SketchCurve.Line(it, foot, head) }
            val (withMiddle, middle) = withPost.addingPoint(8.0, 10.0)
            withMiddle.addingCurve { SketchCurve.Circle(it, middle, 3.0) }.first
        }
    }

    private fun onBulge(p: Vec2) = bulge.point(bulge.parameter(Vec3(p.x, p.y, 0.0))).distanceTo(Vec3(p.x, p.y, 0.0))

    private fun curves() = definition().curves

    private fun line(at: Vec2) = curves().filterIsInstance<SketchCurve.Line>().single { line ->
        line.ends.map { solved().geometry.points.getValue(it) }.any { it.distanceTo(at) < 1e-9 }
    }

    private fun point(id: SketchPointId) = solved().geometry.points.getValue(id)

    private fun split(curve: SketchCurveId, at: Vec2) {
        val place = assertNotNull(splitPlace(definition(), solved(), curve, at))
        part.editSketch(sketch()) { it.split(solved(), place) }
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
    }

    private fun extended(curve: SketchCurveId, at: Vec2) {
        val extension = assertIs<Extension.To>(extension(definition(), solved(), curve, at))
        part.editSketch(sketch()) { it.extended(extension) }
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
    }

    @Test
    fun splitAndExtendAreTheTrimToolsOtherWays() {
        assertEquals(
            listOf(SketchTool.TRIM, SketchTool.SPLIT, SketchTool.EXTEND),
            SketchWays.tools(assertNotNull(SketchWays.of(SketchTool.TRIM))),
        )
    }

    @Test
    fun aLineSplitIsTwoInOneLineMeetingWhereItWasClicked() {
        drawn()
        split(line(Vec2(45.0, 20.0)).id, Vec2(30.0, 21.0))
        val (a, b) = curves().filterIsInstance<SketchCurve.Line>().filter { line ->
            line.ends.all { abs(point(it).y - 20.0) < 1e-9 }
        }.also { assertEquals(2, it.size, "two pieces") }
        assertEquals(a.end, b.start, "they meet at one point")
        assertTrue(point(a.end).distanceTo(Vec2(30.0, 20.0)) < 1e-9, "where it was clicked, on the line: ${point(a.end)}")
        assertTrue(definition().constraints.any { it is SketchConstraint.Collinear }, "held in one line")
    }

    @Test
    fun aClickNearALinesHeldMiddleSplitsItAtThatPoint() {
        part.newSketch()
        part.editSketch(sketch()) { empty ->
            val (withStart, start) = empty.addingPoint(-10.0, 3.0)
            val (withEnd, end) = withStart.addingPoint(23.0, 14.0)
            val (withLine, line) = withEnd.addingCurve { SketchCurve.Line(it, start, end) }
            val (withMiddle, middle) = withLine.addingPoint(6.5, 8.5)
            withMiddle.constrained(SketchConstraint.Midpoint(middle, line))
        }
        val held = definition().constraints.filterIsInstance<SketchConstraint.Midpoint>().single().point
        val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
        val at = camera.project(Vec3(6.9, 8.7, 0.0), 800, 600)!!.pixel
        part.view.sketch.use(SketchTool.SPLIT)
        SketchPointer(part, sketch(), camera, 800 to 600, reach = 8f).click(Offset(at.x.toFloat(), at.y.toFloat()), adding = false)
        val (a, b) = curves().filterIsInstance<SketchCurve.Line>().also { assertEquals(2, it.size, "two pieces") }
        assertEquals(listOf(held, held), listOf(a.end, b.start), "they meet at the point held in the middle")
        assertTrue(SketchConstraint.Equal(a.id, b.id) in definition().constraints, "equal: ${definition().constraints}")
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun aCircleSplitIsTwoHalvesAndASplineSplitTwoStretchesOfItsShape() {
        drawn()
        split(curves().single { it is SketchCurve.Circle }.id, Vec2(11.5, 10.0))
        assertEquals(2, curves().count { it is SketchCurve.Arc && it.radius == 3.0 }, "two halves")
        split(curves().single { it is SketchCurve.Spline }.id, Vec2(20.0, 36.0))
        val splines = curves().filterIsInstance<SketchCurve.Spline>()
        assertEquals(2, splines.size)
        assertEquals(splines[0].end, splines[1].start, "the stretches meet")
        splines.forEach { spline ->
            val shape = solved().geometry.splines.getValue(spline.id)
            (0..20).map { shape.from + (shape.to - shape.from) * it / 20 }.forEach { t ->
                val p = shape.point(t).let { Vec2(it.x, it.y) }
                assertTrue(onBulge(p) < 1e-9, "the bulge's own shape: $p")
            }
        }
    }

    @Test
    fun aLineExtendedReachesTheSplineExactlyAndIsHeldOnIt() {
        drawn()
        val upright = line(Vec2(5.0, 20.0))
        extended(upright.id, Vec2(5.0, 19.0))
        val end = point(upright.end)
        assertTrue(abs(end.x - 5.0) < 1e-9 && onBulge(end) < 1e-9, "on the bulge, straight on up: $end")
        assertTrue(point(upright.start).distanceTo(Vec2(5.0, 10.0)) < 1e-9, "its other end stays")
        assertTrue(definition().constraints.any { it is SketchConstraint.OnCurve && it.point == upright.end }, "held on the bulge")
    }

    @Test
    fun anArcExtendedRunsOnRoundItsCircleToTheNextLine() {
        drawn()
        val arc = curves().filterIsInstance<SketchCurve.Arc>().single()
        extended(arc.id, Vec2(31.0, 15.0))
        val top = point(arc.end)
        assertTrue(abs(top.x - 27.0) < 1e-9 && abs(top.distanceTo(Vec2(30.0, 10.0)) - 5.0) < 1e-9, "where its circle meets the line: $top")
        assertTrue(top.y > 10.0, "on round past the top, the nearer way: $top")
    }

    @Test
    fun anExtendThatCannotSaysWhyAndWhatToDoInstead() {
        drawn()
        val circle =
            assertIs<Extension.Refused>(
                extension(
                    definition(),
                    solved(),
                    curves().single {
                        it is SketchCurve.Circle
                    }.id,
                    Vec2(11.0, 10.0),
                ),
            )
        assertTrue(NOT_EXTENDED in circle.why && circle.remedy.isNotEmpty(), circle.why)
        val spline =
            assertIs<Extension.Refused>(extension(definition(), solved(), curves().single { it is SketchCurve.Spline }.id, Vec2(1.0, 30.0)))
        assertTrue("no curve crosses" in spline.why, "nothing on its run on: ${spline.why}")
        split(line(Vec2(45.0, 20.0)).id, Vec2(30.0, 20.0))
        val joined = assertIs<Extension.Refused>(extension(definition(), solved(), line(Vec2(20.0, 20.0)).id, Vec2(29.0, 20.0)))
        assertTrue("joined" in joined.why, joined.why)
        val upright = line(Vec2(5.0, 10.0))
        assertNull(splitPlace(definition(), solved(), upright.id, Vec2(5.0, 25.0)), "past its end is no place to split it")
    }

    /** The bulge's own cubic at [t], past its ends too: the polynomial its one span is, in Bernstein form. */
    private fun bulgeAt(t: Double): Vec2 {
        val u = 1 - t
        val weights = listOf(u * u * u, 3 * u * u * t, 3 * u * t * t, t * t * t)
        return bulge.points.zip(weights).fold(Vec2(0.0, 0.0)) { sum, (q, w) -> sum + Vec2(q.x, q.y) * w }
    }

    @Test
    fun aSplineOfItsOwnShapeExtendedRunsOnByItsOwnCubicToTheNextCurve() {
        drawn()
        // An upright line at x = -6, which the bulge's own cubic reaches on past its end at (0, 30).
        part.editSketch(sketch()) { s ->
            val (withLow, low) = s.addingPoint(-6.0, 0.0)
            val (withHigh, high) = withLow.addingPoint(-6.0, 40.0)
            withHigh.addingCurve { SketchCurve.Line(it, low, high) }.first
        }
        val spline = curves().single { it is SketchCurve.Spline } as SketchCurve.Spline
        extended(spline.id, Vec2(1.0, 30.0))
        val end = point(spline.end)
        assertTrue(abs(end.x + 6.0) < 1e-9, "on the line: $end")
        assertTrue(definition().constraints.any { it is SketchConstraint.OnCurve && it.point == spline.end }, "held on it")
        val shape = solved().geometry.splines.getValue(spline.id)
        assertTrue(point(spline.start).distanceTo(Vec2(40.0, 30.0)) < 1e-9, "its other end stays")
        (0..40).map { shape.from + (shape.to - shape.from) * it / 40 }.forEach { t ->
            val p = shape.point(t).let { Vec2(it.x, it.y) }
            val nearest = (0..4000).minOf { bulgeAt(it / 2000.0).distanceTo(p) }
            assertTrue(nearest < 0.05, "on the bulge's own cubic, run on: $p")
        }
        val reached = (0..2000).map { 1 + it / 2000.0 }.first { bulgeAt(it).x <= -6.0 }
        assertTrue(bulgeAt(reached).distanceTo(end) < 0.05, "where the cubic itself reaches the line: ${bulgeAt(reached)}, $end")
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun anExtendThatReachesACornerJoinsItsPoint() {
        drawn()
        // A line from (5, 25) to (15, 25): the upright at x = 5 reaches its end.
        part.editSketch(sketch()) { s ->
            val (withA, a) = s.addingPoint(5.0, 25.0)
            val (withB, b) = withA.addingPoint(15.0, 25.0)
            withB.addingCurve { SketchCurve.Line(it, a, b) }.first
        }
        val corner = definition().points.single { it.x == 5.0 && it.y == 25.0 }.id
        val upright = line(Vec2(5.0, 20.0))
        extended(upright.id, Vec2(5.0, 19.0))
        assertTrue(point(upright.end).distanceTo(Vec2(5.0, 25.0)) < 1e-9, "at the corner: ${point(upright.end)}")
        assertTrue(SketchConstraint.Coincident(upright.end, corner) in definition().constraints, "one with its point")
        assertTrue(
            definition().constraints.none {
                it is SketchConstraint.OnCurve && it.point == upright.end
            },
            "not a new point on the line",
        )
    }

    @Test
    fun anExtendTakesOffTheDimensionThatHeldItsEndAndSaysSo() {
        drawn()
        val upright = line(Vec2(5.0, 20.0))
        part.editSketch(sketch()) { it.constrained(SketchConstraint.Distance(upright.start, upright.end, "10 mm")) }
        val extension = assertIs<Extension.To>(extension(definition(), solved(), upright.id, Vec2(5.0, 19.0)))
        val said = assertNotNull(extendDropped(definition().heldAgainst(extension)))
        assertTrue("dimension" in said && said.startsWith("Extend"), said)
        part.editSketch(sketch()) { it.extended(extension) }
        assertEquals(emptySet(), solved().conflicting, "${solved().problem}")
        assertTrue(definition().constraints.none { it is SketchConstraint.Distance }, "the length goes with the extend")
        assertTrue(onBulge(point(upright.end)) < 1e-9, "on the bulge")
        assertNull(extendDropped(emptyList()), "nothing said where nothing was taken off")
    }

    @Test
    fun aSplitKeepsWhetherTheCurveIsConstructionAndWhatTouchesWhereItEnds() {
        drawn()
        val arc = curves().filterIsInstance<SketchCurve.Arc>().single()
        // A construction line from (35, 0) up to the arc's right end at (35, 10), touching it there.
        part.editSketch(sketch()) { s ->
            val (withFar, far) = s.addingPoint(35.0, 0.0)
            val (withLine, line) = withFar.addingCurve { SketchCurve.Line(it, far, arc.start, construction = true) }
            withLine.constrained(SketchConstraint.Tangent(line, arc.id, arc.start))
        }
        val tangent = curves().filterIsInstance<SketchCurve.Line>().single { it.construction }
        split(tangent.id, Vec2(35.0, 5.0))
        val pieces = curves().filterIsInstance<SketchCurve.Line>().filter { line -> line.ends.all { abs(point(it).x - 35.0) < 1e-9 } }
        assertEquals(2, pieces.size)
        assertTrue(pieces.all { it.construction }, "construction pieces of a construction line")
        val held = definition().constraints.filterIsInstance<SketchConstraint.Tangent>().single()
        assertEquals(pieces.single { arc.start in it.ends }.id, held.line, "touching where it ends, on the piece there")
        split(arc.id, Vec2(33.5, 13.5))
        val arcs = curves().filterIsInstance<SketchCurve.Arc>()
        assertTrue(arcs.none { it.construction }, "solid pieces of a solid arc")
        assertEquals(
            arcs.single {
                arc.start in it.ends
            }.id,
            definition().constraints.filterIsInstance<SketchConstraint.Tangent>().single().curve,
        )
    }
}
