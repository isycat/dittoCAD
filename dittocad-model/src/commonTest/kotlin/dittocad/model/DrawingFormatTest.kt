package dittocad.model

import dittocad.model.document.BodyId
import dittocad.model.document.CuttingLine
import dittocad.model.document.DimensionKind
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProjectionAngle
import dittocad.model.document.SheetPoint
import dittocad.model.document.SheetSize
import dittocad.model.document.TitleBlock
import dittocad.model.document.UsedEdge
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Drawings are kept in the document: written and read back whole, and absent from a file that has none. */
class DrawingFormatTest {
    @Test
    fun aDrawingReadsBackAsItWasSaved() {
        val (document, id) = Document.of(Part()).addingDrawing("Plate", PartId("P1"))
        val drawn = document.updatingDrawing(id) { drawing ->
            val titled = TitleBlock(number = "WB-0042", revision = "B", date = "2026-11-13", drawnBy = "A. Drafter", material = "S235 JR")
            val (withFront, front) = drawing.copy(
                size = SheetSize.A2,
                projection = ProjectionAngle.THIRD,
                scale = "1:2",
                titleBlock = titled,
            )
                .addingView(ViewKind.Base(ViewDirection.FRONT), SheetPoint(100.0, 150.5))
            val (withSide, side) = withFront.addingView(ViewKind.Projected(front, ViewSide.LEFT), SheetPoint(250.0, 0.0), "1:1")
            val rim = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F2.side0"), FaceReference("F1.top")))
            withSide
                .addingView(
                    ViewKind.Section(side, CuttingLine.ACROSS, "thickness / 2", flipped = true, label = "C"),
                    SheetPoint(0.0, 60.0),
                ).first
                .addingView(ViewKind.Detail(front, SheetPoint(-3.5, 2.0), "4 mm"), SheetPoint(300.0, 200.0)).first
                .addingDimension(front, DimensionKind.Diameter(rim), offset = -4.0).first
                .let { it.updatingDimension(it.dimensions.last().id) { dimension -> dimension.copy(slide = 2.5, turn = -0.75) } }
        }
        assertEquals(drawn, DocumentFormat.decode(DocumentFormat.encode(drawn)))
        assertTrue("\"kind\": \"section\"" in DocumentFormat.encode(drawn))
        // What is left blank is not written.
        assertTrue("\"approvedBy\"" !in DocumentFormat.encode(drawn) && "\"drawnBy\": \"A. Drafter\"" in DocumentFormat.encode(drawn))
    }

    @Test
    fun aDocumentWithoutDrawingsWritesNone() {
        assertTrue("drawings" !in DocumentFormat.encode(Document.of(Part())))
    }

    @Test
    fun removingADrawingLeavesItsPart() {
        val (document, id) = Document.of(Part()).addingDrawing("Plate", PartId("P1"))
        assertEquals(Document.of(Part()).copy(nextDrawing = 2), document.removingDrawing(id))
    }
}
