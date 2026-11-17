package dittocad.ui

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.splineOf
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Trimming a spline: the piece between the crossings either side of the trim goes, what is left keeps the spline's
 * very shape, and ends exactly where the curve that cut it crosses it.
 */
class SplineTrimTest {
    private val bulge = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
    )
    private val part = Session(Part(), "plate")

    private fun sketch() = checkNotNull(part.view.sketch.feature)

    private fun definition() = (part.part.feature(sketch()).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch())

    /** The bulge drawn alone, both its ends held, and an upright line at x = 20 across it, and a circle round (8, 33). */
    private fun drawn() {
        part.newSketch()
        part.editSketch(sketch()) { empty ->
            val (withStart, start) = empty.addingPoint(40.0, 30.0)
            val (withEnd, end) = withStart.addingPoint(0.0, 30.0)
            val (withSpline, _) = withEnd.addingCurve { splineOf(it, start, end, bulge) }
            val (withLow, low) = withSpline.addingPoint(20.0, 20.0)
            val (withHigh, high) = withLow.addingPoint(20.0, 45.0)
            val (withLine, line) = withHigh.addingCurve { SketchCurve.Line(it, low, high) }
            val (withCentre, centre) = withLine.addingPoint(8.0, 33.0)
            withCentre.addingCurve { SketchCurve.Circle(it, centre, 3.0) }.first
                .constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, start, "40 mm"))
                .constrained(SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, start, "30 mm"))
                .constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, end, "0 mm"))
                .constrained(SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, end, "30 mm"))
                .constrained(SketchConstraint.Vertical(line))
                .constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, low, "20 mm"))
        }
    }

    private fun spline(): SketchCurve.Spline = definition().curves.filterIsInstance<SketchCurve.Spline>().single()

    private fun onBulge(p: Vec2) = bulge.point(bulge.parameter(Vec3(p.x, p.y, 0.0))).distanceTo(Vec3(p.x, p.y, 0.0))

    @Test
    fun aSplineTrimmedPastALineKeepsItsShapeAndEndsOnTheLine() {
        drawn()
        val piece =
            assertNotNull(trimPiece(definition(), solved(), spline().id, Vec2(30.0, 34.0)), "the stretch from the start to the line")
        part.editSketch(sketch()) { it.trimmed(solved(), piece) }
        assertEquals(emptySet(), solved().conflicting)
        val left = spline()
        val ends = left.ends.map { solved().geometry.points.getValue(it) }
        assertTrue(ends.any { abs(it.x - 20.0) < 1e-9 && onBulge(it) < 1e-9 }, "it starts where the line crosses the bulge: $ends")
        assertTrue(ends.any { it.distanceTo(Vec2(0.0, 30.0)) < 1e-9 }, "and ends where the bulge did: $ends")
        val shape = solved().geometry.splines.getValue(left.id)
        (0..40).map { shape.from + (shape.to - shape.from) * it / 40 }.forEach { t ->
            val p = shape.point(t).let { Vec2(it.x, it.y) }
            assertTrue(onBulge(p) < 1e-9 && p.x <= 20.0 + 1e-9, "the bulge's own shape, left of the line: $p")
        }
        assertTrue(definition().constraints.any { it is SketchConstraint.OnCurve }, "its new end held on the line")
    }

    @Test
    fun aSplineTrimmedBetweenACircleAndALineLosesOnlyThatStretch() {
        drawn()
        // Between the line at x = 20 and the circle round (8, 33): the bulge crosses the circle twice, the nearer at x > 8.
        val piece = assertNotNull(trimPiece(definition(), solved(), spline().id, Vec2(15.0, 34.0)))
        val (from, to) = assertNotNull(piece.from) to assertNotNull(piece.to)
        val at = listOf(from.at, to.at)
        assertTrue(at.any { abs(it.x - 20.0) < 1e-9 }, "one end at the line: $at")
        assertTrue(at.any { abs(it.distanceTo(Vec2(8.0, 33.0)) - 3.0) < 1e-9 }, "the other on the circle: $at")
        assertTrue(at.all { onBulge(it) < 1e-9 }, "both on the bulge")
        part.editSketch(sketch()) { it.trimmed(solved(), piece) }
        assertEquals(2, definition().curves.count { it is SketchCurve.Spline }, "a piece either side")
        assertEquals(emptySet(), solved().conflicting)
    }
}
