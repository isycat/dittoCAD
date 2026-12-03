package dittocad.drawing

import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.MovedCopies
import dittocad.model.document.BodyId
import dittocad.model.document.CuttingLine
import dittocad.model.document.DimensionKind
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SheetPoint
import dittocad.model.document.UsedEdge
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.LaidOut
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A drawing of a mirror image reads its source's one solid through the reflection: drawing, sectioning and measuring it
 * lay out no volume and copy no body, and it shows what a drawing of the same shape made where the image is shows, line
 * for line, cut for cut and size for size.
 */
class MirroredDrawingTest {
    /** A 60 × 40 × 20 plate at [x] with a hole of radius 8 mm through it 30 mm in. */
    private fun plate(part: Part, x: Double): Part = part
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm", origin = listOf("$x mm", "0 mm", "0 mm")))
        .first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "-60 mm",
                origin = listOf("${x + 30.0} mm", "20 mm", "40 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    // The plate (F1, holed by F2) and its mirror image in the YZ plane (F3); the same two made where they stand (F1, F3).
    private val mirrored = plate(Part(), 0.0).adding("image", MirrorFeature(FeatureId("F1"), body = BodyId("F1"))).first
    private val madeThere = plate(plate(Part(), 0.0), -60.0)

    private val drawing = run {
        val sheet = Drawing(DrawingId("D1"), "Plates", PartId("P1"))
        val (withFront, front) = sheet.addingView(ViewKind.Base(ViewDirection.FRONT), SheetPoint(150.0, 200.0))
        val (withTop, _) = withFront.addingView(ViewKind.Projected(front, ViewSide.ABOVE), SheetPoint(150.0, 80.0))
        withTop.addingView(ViewKind.Section(front, CuttingLine.ACROSS, "0 mm"), SheetPoint(150.0, 120.0)).first
    }

    /** Points along [line], none further apart than [STEP]. */
    private fun along(line: ViewLine): List<Vec2> = line.points.zipWithNext { a, b ->
        val pieces = maxOf(1, ceil(a.distanceTo(b) / STEP).toInt())
        (0 until pieces).map { a + (b - a) * (it.toDouble() / pieces) }
    }.flatten() + line.points.last()

    /** How far [point] is from [line]. */
    private fun ViewLine.from(point: Vec2): Double = points.zipWithNext { a, b ->
        val run = b - a
        val t = if (run.length == 0.0) 0.0 else (((point - a) dot run) / (run dot run)).coerceIn(0.0, 1.0)
        point.distanceTo(a + run * t)
    }.minOrNull() ?: point.distanceTo(points.single())

    /**
     * Whether [actual] draws what [expected] draws, however each splits its lines: every point along a line of either
     * lies on a line of the same kind of the other, to within the chord the meshes stray from the faces by.
     */
    private fun assertDrawsAlike(expected: List<ViewLine>, actual: List<ViewLine>, what: String) {
        listOf(expected to actual, actual to expected).forEach { (one, other) ->
            one.forEach { line ->
                along(line).forEach { point ->
                    assertTrue(
                        other.any { it.kind == line.kind && it.from(point) <= NEAR },
                        "$what: ${line.kind} at $point drawn in one and not the other",
                    )
                }
            }
        }
    }

    private fun edge(body: String, first: String, second: String) =
        UsedEdge(BodyId(body), EdgeReference(FaceReference(first), FaceReference(second)))

    @Test
    fun aMirrorImageIsDrawnSectionedAndMeasuredWithNothingLaidOut() {
        val image = edge("F3", "F3.F1.top", "F3.F1.side0")
        val rim = edge("F3", "F3.F2.side0", "F3.F1.top")
        val (front, top, section) = drawing.views.map { it.id }
        val measured = drawing
            .addingDimension(front, DimensionKind.Distance(EdgeAnchor(image, EdgePoint.FIRST), EdgeAnchor(image, EdgePoint.LAST))).first
            .addingDimension(top, DimensionKind.Diameter(rim)).first
        val evaluation = Evaluator().evaluate(mirrored)
        assertEquals(emptyList(), evaluation.problems)
        val before = LaidOut.count to MovedCopies.bodies
        val drawn = DrawingEvaluator().evaluate(measured, evaluation)
        assertEquals(before, LaidOut.count to MovedCopies.bodies, "volumes laid out, bodies copied, drawing")
        assertEquals(emptyList(), drawn.problems)
        assertEquals(listOf("60", "Ø16"), drawn.dimensions.map { it.text }, "the image's edges measured where it is")
        val made = DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(madeThere))
        val cuts = { views: List<DrawnView> -> views.single { it.view.id == section }.cuts.map { it.size }.sorted() }
        assertEquals(listOf(2, 2), cuts(drawn.views), "the plate and its image each cut round its hole")
        assertEquals(cuts(made.views), cuts(drawn.views), "cut as the same shape made there is")
    }

    @Test
    fun aMirrorImageIsSeenFromEveryWayAsTheSameShapeMadeWhereItIs() {
        val views = ViewDirection.entries.fold(Drawing(DrawingId("D2"), "Ways", PartId("P1"))) { sheet, direction ->
            sheet.addingView(ViewKind.Base(direction), SheetPoint(100.0, 100.0)).first
        }
        val drawn = DrawingEvaluator().evaluate(views, Evaluator().evaluate(mirrored))
        val made = DrawingEvaluator().evaluate(views, Evaluator().evaluate(madeThere))
        drawn.views.zip(made.views).forEach { (view, same) -> assertDrawsAlike(same.lines, view.lines, "${view.view.kind}") }
    }

    private companion object {
        const val NEAR = 2 * DrawingEvaluator.DEFAULT_CHORD

        /** The most, in millimetres, two points looked at along a line are apart. */
        const val STEP = 0.05
    }
}
