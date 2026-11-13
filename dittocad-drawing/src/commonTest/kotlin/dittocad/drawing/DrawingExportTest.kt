package dittocad.drawing

import dittocad.exchange.dxf.Dxf
import dittocad.exchange.dxf.DxfCurve
import dittocad.exchange.sheet.SheetMark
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
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SheetPoint
import dittocad.model.document.TitleBlock
import dittocad.model.document.UsedEdge
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A drawing of a plate with a hole, with every kind of view and dimension, written as PDF, DXF and SVG. */
class DrawingExportTest {
    private val plate = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "-60 mm",
                origin = listOf("30 mm", "20 mm", "40 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    private val drawn: DrawnDrawing by lazy {
        val titled = TitleBlock(number = "PL-001", revision = "A", drawnBy = "A. Drafter", material = "S235 JR")
        val (withFront, front) = Drawing(DrawingId("D1"), "Plate", PartId("P1"), scale = "2:1", titleBlock = titled)
            .addingView(ViewKind.Base(ViewDirection.FRONT), SheetPoint(110.0, 210.0))
        val (withTop, top) = withFront.addingView(ViewKind.Projected(front, ViewSide.ABOVE), SheetPoint(0.0, 90.0))
        val rim = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F2.side0"), FaceReference("F1.top")))
        val frontTop = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
        val drawing = withTop
            .addingView(ViewKind.Section(front, CuttingLine.UPRIGHT, "0 mm"), SheetPoint(260.0, 0.0)).first
            .addingView(ViewKind.Base(ViewDirection.ISOMETRIC), SheetPoint(260.0, 90.0), scale = "1:1").first
            .addingView(ViewKind.Detail(top, SheetPoint(-30.0, -20.0), "8 mm"), SheetPoint(330.0, 210.0)).first
            .addingDimension(
                front,
                DimensionKind.Distance(EdgeAnchor(frontTop, EdgePoint.FIRST), EdgeAnchor(frontTop, EdgePoint.LAST)),
            ).first
            .addingDimension(top, DimensionKind.Diameter(rim)).first
        DrawingEvaluator().evaluate(drawing, Evaluator().evaluate(plate)).also { assertEquals(emptyList(), it.problems) }
    }

    @Test
    fun thePdfIsOnePageWhoseTableFindsEveryObject() {
        val pdf = SheetLayout.pdf(drawn, "Plate")
        assertTrue(pdf.startsWith("%PDF-1.4\n"))
        assertTrue(pdf.endsWith("%%EOF\n"))
        assertTrue(pdf.all { it.code < 128 }, "the file has characters past ASCII")
        val start = pdf.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        assertTrue(pdf.startsWith("xref\n", start))
        val offsets = pdf.substring(start).lines().drop(3).takeWhile { it.endsWith(" n ") }.map { it.take(10).toInt() }
        assertEquals(6, offsets.size)
        offsets.forEachIndexed { index, offset ->
            assertTrue(pdf.startsWith("${index + 1} 0 obj\n", offset), "object ${index + 1} is not at $offset")
        }
        val stream = pdf.substringAfter("stream\n").substringBefore("\nendstream")
        assertEquals(pdf.substringAfter("/Length ").substringBefore(' ').toInt(), stream.length)
        // A3 landscape in points.
        assertTrue("/MediaBox [0 0 1190.5512 841.8898]" in pdf)
        assertTrue("(\\330) " !in stream && "\\33016" in stream, "the diameter is not written as Ø16")
        writeOut("plate.pdf", pdf)
    }

    @Test
    fun theDxfReadsBackAsItsLinesAndCircles() {
        val dxf = SheetLayout.dxf(drawn, "Plate")
        val read = Dxf.read(dxf)
        val picture = SheetLayout.picture(drawn, "Plate")
        val lines = picture.marks.filterIsInstance<dittocad.exchange.sheet.SheetMark.Path>().sumOf {
            (it.points.size - 1) +
                if (it.closed) 1 else 0
        }
        val arcs = picture.marks.count { it is dittocad.exchange.sheet.SheetMark.Arc }
        assertEquals(lines, read.curves.count { it is DxfCurve.Line })
        assertEquals(arcs, read.curves.count { it is DxfCurve.Arc || it is DxfCurve.Circle })
        // The hole seen from above is a circle of radius 16 on paper at 2:1.
        assertTrue(read.curves.any { it is DxfCurve.Circle && kotlin.math.abs(it.radius - 16.0) < 1e-9 })
        assertTrue("%%c16" in dxf)
        assertTrue("\nHidden\n" in dxf && "\nDASHED\n" in dxf)
        writeOut("plate.dxf", dxf)
    }

    @Test
    fun theSvgIsTheSheetInMillimetresEveryMarkOnItsLayer() {
        val picture = SheetLayout.picture(drawn, "Plate")
        val svg = SheetLayout.svg(drawn, "Plate")
        assertTrue(svg.startsWith("<?xml") && svg.trimEnd().endsWith("</svg>"))
        assertTrue("width=\"420mm\" height=\"297mm\" viewBox=\"0 0 420 297\"" in svg, "an A3 sheet")
        // Each line, arc and fill one path, each text one text, in the order drawn.
        val drawnMarks = picture.marks.count { it !is SheetMark.Text && (it !is SheetMark.Path || it.points.size >= 2) }
        assertEquals(drawnMarks, Regex("<path ").findAll(svg).count())
        assertEquals(picture.marks.count { it is SheetMark.Text }, Regex("<text ").findAll(svg).count())
        assertTrue("<path class=\"hidden\"" in svg && "path.hidden { stroke-width: 0.25; stroke-dasharray: 3 0.75 }" in svg)
        assertTrue(">SECTION A-A</text>" in svg)
        // The title block says what the user wrote in it, and leaves blank what they did not.
        listOf(">PL-001<", ">A<", ">A. Drafter<", ">S235 JR<", ">Approved by<").forEach { assertTrue(it in svg, "no $it") }
        val approved = picture.marks.filterIsInstance<SheetMark.Text>().single { it.text == "Approved by" }
        assertTrue(picture.marks.filterIsInstance<SheetMark.Text>().none { it.at.x == approved.at.x && it.at.y < approved.at.y })
        writeOut("plate.svg", svg)
    }
}
