package dittocad.drawing

import dittocad.kernel.math.Vec2
import dittocad.model.document.BodyId
import dittocad.model.document.CuttingLine
import dittocad.model.document.DimensionKind
import dittocad.model.document.DistanceWay
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectionAngle
import dittocad.model.document.SheetPoint
import dittocad.model.document.UsedEdge
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A 60 x 40 x 20 plate with a hole of radius 8 mm through it at (30, 20), drawn: what each kind of view shows of it. */
class DrawingViewsTest {
    private val plate = Part()
        .withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "thickness")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "-60 mm",
                origin = listOf("30 mm", "20 mm", "40 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    private val sheet = Drawing(DrawingId("D1"), "Plate", PartId("P1"))

    private fun front(drawing: Drawing = sheet) = drawing.addingView(ViewKind.Base(ViewDirection.FRONT), SheetPoint(100.0, 200.0))

    private fun close(expected: Double, actual: Double, within: Double = 1e-6) =
        assertTrue(abs(expected - actual) <= within, "expected $expected, was $actual")

    private fun xs(lines: List<ViewLine>) = lines.flatMap { it.points }.map { it.x }

    @Test
    fun theStandardViewsStandApartOnTheSheetInEitherProjection() {
        val evaluation = Evaluator().evaluate(plate)
        val box = evaluation.bodies.values.map { it.bounds }.reduce(dittocad.kernel.math.Aabb::union)
        listOf(ProjectionAngle.FIRST, ProjectionAngle.THIRD).forEach { projection ->
            val drawn = DrawingEvaluator().evaluate(StandardSheet.laidOut(sheet.copy(projection = projection), box), evaluation)
            assertEquals(4, drawn.views.size)
            val (width, height) = sheet.sheet
            drawn.views.forEach { view ->
                val (low, high) = view.extent
                assertTrue(low.x > 0 && low.y > 0 && high.x < width && high.y < height, "${view.view.kind} is on the sheet")
            }
            drawn.views.forEachIndexed { index, one ->
                drawn.views.drop(index + 1).forEach { other ->
                    val (a, b) = one.extent to other.extent
                    val apart = a.second.x < b.first.x || b.second.x < a.first.x || a.second.y < b.first.y || b.second.y < a.first.y
                    assertTrue(apart, "${one.view.kind} and ${other.view.kind} overlap in $projection angle")
                }
            }
        }
    }

    /**
     * A wall at the back of a plain plate, half hidden from the front by a block before it: the wall's top edge is hidden
     * exactly as far as the block reaches across, and seen from there on.
     */
    @Test
    fun anEdgeIsHiddenExactlyAsFarAsTheFaceBeforeItReaches() {
        val stepped = Part()
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
            .adding(
                "block",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("30 mm", "10 mm"),
                    "20 mm",
                    origin = listOf("0 mm", "0 mm", "20 mm"),
                    operation = Operation.Add(),
                ),
            ).first
            .adding(
                "wall",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("60 mm", "10 mm"),
                    "10 mm",
                    origin = listOf("0 mm", "30 mm", "20 mm"),
                    operation = Operation.Add(),
                ),
            ).first
        val (drawing, id) = front()
        val view = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(stepped)).views.single { it.view.id == id }
        // The part's middle is at x 30, z 20: the wall's top, at z 30, is 10 mm up, and the block ends 30 mm in, at 0.
        val top = view.lines.filter { line -> line.points.all { abs(it.y - 10.0) < 1e-9 } }
        val hiddenEnd = top.filter { it.kind == LineKind.HIDDEN }.flatMap { it.points }.maxOf { it.x }
        val seenStart = top.filter { it.kind == LineKind.VISIBLE }.flatMap { it.points }.filter { it.x > -1e-6 }.minOf { it.x }
        close(0.0, hiddenEnd, 1e-6)
        close(0.0, seenStart, 1e-6)
    }

    @Test
    fun aFrontViewShowsTheOutlineAndTheHoleHidden() {
        val (drawing, id) = front()
        val drawn = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate))
        assertEquals(emptyList(), drawn.problems)
        val view = drawn.views.single { it.view.id == id }
        val visible = view.lines.filter { it.kind == LineKind.VISIBLE }
        val hidden = view.lines.filter { it.kind == LineKind.HIDDEN }
        // The outline is the 60 x 20 box about the middle.
        close(-30.0, xs(visible).min())
        close(30.0, xs(visible).max())
        close(-10.0, visible.flatMap { it.points }.minOf { it.y })
        close(10.0, visible.flatMap { it.points }.maxOf { it.y })
        // The hole's outline runs top to bottom, hidden, 8 mm either side of the middle, found on the exact faces.
        assertTrue(hidden.isNotEmpty(), "no hidden lines")
        hidden.forEach { line -> line.points.forEach { assertTrue(abs(abs(it.x) - 8.0) < 1e-9, "hidden line off the hole at $it") } }
        val hiddenRun = hidden.flatMap { it.points }.map { it.y }
        close(-10.0, hiddenRun.min(), 1e-6)
        close(10.0, hiddenRun.max(), 1e-6)
        // On the sheet at 1:1, its middle is where it was placed.
        assertEquals(Vec2(100.0, 200.0), view.onSheet(Vec2(0.0, 0.0)))
    }

    @Test
    fun aTopViewDrawsTheHoleAsItsCircle() {
        val (drawing, _) = sheet.addingView(ViewKind.Base(ViewDirection.TOP), SheetPoint(100.0, 100.0))
        val view = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate)).views.single()
        val arcs = view.lines.mapNotNull { it.arc }.filter { it.radius == 8.0 }
        assertTrue(arcs.isNotEmpty(), "the hole is not drawn as a circle")
        arcs.forEach {
            close(0.0, it.centre.x)
            close(0.0, it.centre.y)
        }
        // The rim at the top is seen whole.
        assertTrue(
            view.lines.any { line ->
                line.kind == LineKind.VISIBLE &&
                    line.arc?.let { abs(it.to - it.from - 2 * kotlin.math.PI) < 1e-9 } == true
            },
        )
    }

    @Test
    fun aProjectedViewStaysInLineWithItsView() {
        val (withFront, frontId) = front()
        val (drawing, sideId) = withFront.addingView(ViewKind.Projected(frontId, ViewSide.RIGHT), SheetPoint(30.0, 77.0))
        val drawn = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate))
        val front = drawn.views.single { it.view.id == frontId }
        val side = drawn.views.single { it.view.id == sideId }
        assertEquals(front.at.y, side.at.y)
        assertEquals(30.0, side.at.x)
        // From the right the plate is 40 deep across and 20 high.
        val points = side.lines.filter { it.kind == LineKind.VISIBLE }.flatMap { it.points }
        close(40.0, points.maxOf { it.x } - points.minOf { it.x })
        close(20.0, points.maxOf { it.y } - points.minOf { it.y })
    }

    @Test
    fun aSectionThroughTheHoleHatchesWhatTheCutLeaves() {
        val (withFront, frontId) = front()
        val (drawing, sectionId) = withFront.addingView(ViewKind.Section(frontId, CuttingLine.ACROSS, "0 mm"), SheetPoint(100.0, 120.0))
        val drawn = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate))
        assertEquals(emptyList(), drawn.problems)
        val section = drawn.views.single { it.view.id == sectionId }
        // Cut level through the plate's middle height, seen from below looking up: the cut face is the plate's 60 x 40
        // outline with the hole's 16 mm circle through it, one region of two loops.
        assertEquals(1, section.cuts.size)
        assertEquals(2, section.cuts.single().size)
        assertEquals("SECTION A-A", section.title)
        assertTrue(section.lines.none { it.kind == LineKind.HIDDEN })
        val picture = SheetLayout.picture(drawn, "Plate")
        val hatching = picture.marks.filter { it.layer == dittocad.exchange.sheet.Layer.HATCHING }
        assertTrue(hatching.isNotEmpty(), "nothing hatched")
        // No hatching inside the hole: every hatch line's middle is at least the hole's radius from its centre.
        val hole = section.onSheet(Vec2(0.0, 0.0))
        hatching.map { it as dittocad.exchange.sheet.SheetMark.Path }.forEach { path ->
            val middle = (path.points[0] + path.points[1]) * 0.5
            assertTrue(middle.distanceTo(hole) >= 8.0 - 1e-6 || abs(middle.x - hole.x) > 8.0, "hatched inside the hole at $middle")
        }
    }

    @Test
    fun aDetailShowsOnlyWhatIsInItsCircleLarger() {
        val (withFront, frontId) = front()
        val (drawing, detailId) = withFront.addingView(ViewKind.Detail(frontId, SheetPoint(30.0, 10.0), "5 mm"), SheetPoint(250.0, 200.0))
        val drawn = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate))
        val detail = drawn.views.single { it.view.id == detailId }
        assertEquals(2.0, detail.scale)
        assertEquals("DETAIL B (2:1)", detail.title)
        assertTrue(detail.lines.isNotEmpty())
        detail.lines.flatMap { it.points }.forEach { assertTrue(it.length <= 5.0 + 1e-9, "$it is outside the detail's circle") }
    }

    @Test
    fun dimensionsMeasureThePartAsItIsNow() {
        val (withFront, frontId) = front()
        val (withTop, topId) = withFront.addingView(ViewKind.Projected(frontId, ViewSide.ABOVE), SheetPoint(100.0, 80.0))
        val frontTop = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
        val upright = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side3")))
        val rim = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F2.side0"), FaceReference("F1.top")))
        val drawing = withTop
            .addingDimension(
                frontId,
                DimensionKind.Distance(EdgeAnchor(frontTop, EdgePoint.FIRST), EdgeAnchor(frontTop, EdgePoint.LAST)),
            ).first
            .addingDimension(
                frontId,
                DimensionKind.Distance(EdgeAnchor(upright, EdgePoint.FIRST), EdgeAnchor(upright, EdgePoint.LAST), DistanceWay.UPRIGHT),
            ).first
            .addingDimension(topId, DimensionKind.Diameter(rim)).first
            .addingDimension(frontId, DimensionKind.Radius(rim)).first
        val evaluator = Evaluator()
        val drawings = DrawingEvaluator()
        val drawn = drawings.evaluate(drawing, evaluator.evaluate(plate))
        assertEquals(listOf("60", "20", "Ø16"), drawn.dimensions.map { it.text })
        // The radius on the front view sees the hole edge on: the problem says so, and how to fix it.
        val slanted = drawn.problems.single()
        assertEquals(drawing.dimensions[3].id, slanted.dimension)
        assertTrue("slanted" in slanted.said)
        // A thicker plate: the upright dimension follows it, with nothing in the drawing changed.
        val thicker = drawings.evaluate(drawing, evaluator.evaluate(plate.withParameter("thickness", "32.5 mm")))
        assertEquals(listOf("60", "32.5", "Ø16"), thicker.dimensions.map { it.text })
    }

    @Test
    fun anEdgeThatGoesAwayIsAProblemNotAGuess() {
        val (withFront, frontId) = front()
        val gone = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F9.top"), FaceReference("F1.side0")))
        val drawing = withFront.addingDimension(frontId, DimensionKind.Radius(gone)).first
        val drawn = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate))
        assertEquals(emptyList(), drawn.dimensions)
        assertTrue("not in the part any more" in drawn.problems.single().said)
    }

    @Test
    fun aViewIsProjectedAgainOnlyWhenWhatItShowsChanged() {
        val (withFront, frontId) = front()
        val (drawing, _) = withFront.addingView(ViewKind.Projected(frontId, ViewSide.RIGHT), SheetPoint(250.0, 200.0))
        val evaluator = Evaluator()
        val drawings = DrawingEvaluator()
        val evaluation = evaluator.evaluate(plate)
        drawings.evaluate(drawing, evaluation)
        assertEquals(2, drawings.work.projected)
        // Moving a view on the sheet, or evaluating the same part again, projects nothing again.
        drawings.evaluate(drawing.updatingView(frontId) { it.copy(at = SheetPoint(120.0, 210.0)) }, evaluator.evaluate(plate))
        assertEquals(2, drawings.work.projected)
        // An edit to the part projects both again.
        drawings.evaluate(drawing, evaluator.evaluate(plate.withParameter("thickness", "25 mm")))
        assertEquals(4, drawings.work.projected)
    }

    @Test
    fun removingAViewRemovesWhatIsMadeFromIt() {
        val (withFront, frontId) = front()
        val (withSide, sideId) = withFront.addingView(ViewKind.Projected(frontId, ViewSide.RIGHT), SheetPoint(250.0, 200.0))
        val (drawing, _) = withSide.addingView(ViewKind.Detail(sideId, SheetPoint(0.0, 0.0)), SheetPoint(250.0, 100.0))
        assertEquals(emptyList(), drawing.removingView(frontId).views)
    }
}
