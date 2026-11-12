package dittocad.drawing

import dittocad.kernel.math.Vec2
import dittocad.model.document.BodyId
import dittocad.model.document.DimensionId
import dittocad.model.document.DimensionKind
import dittocad.model.document.DrawingDimension
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.UsedEdge
import dittocad.model.document.ViewId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A dimension's value dragged on the sheet goes where it is let go: off and along a distance's line, or round a circle. */
class DimensionDragTest {
    private val edge = UsedEdge(BodyId("F1"), EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
    private val dimension = DrawingDimension(DimensionId("M1"), ViewId("V1"), DimensionKind.Diameter(edge))

    private fun linear(placed: DrawingDimension, to: Vec2 = Vec2(140.0, 100.0)) = DrawnDimension.Linear(
        placed.copy(kind = DimensionKind.Distance(EdgeAnchor(edge, EdgePoint.FIRST), EdgeAnchor(edge, EdgePoint.LAST))),
        Vec2(100.0, 100.0),
        to,
        Vec2(1.0, 0.0),
        40.0,
        "40",
    )

    private fun round(placed: DrawingDimension) = DrawnDimension.Round(placed, Vec2(100.0, 100.0), 8.0, diameter = true, 16.0, "Ø16")

    private fun assertNear(expected: Vec2, actual: Vec2) = assertTrue(expected.distanceTo(actual) < 1e-9, "$expected, not $actual")

    @Test
    fun aDistancesValueGoesWhereItIsDragged() {
        val drawn = linear(dimension)
        listOf(Vec2(130.0, 125.0), Vec2(90.0, 80.0), Vec2(160.0, 112.0)).forEach { to ->
            val moved = SheetLayout.dragged(drawn, to)
            assertNear(to, SheetLayout.valueAt(linear(moved)))
        }
        // Below what it measures, the line stands below it.
        assertTrue(SheetLayout.dragged(drawn, Vec2(120.0, 80.0)).offset < 0)
    }

    @Test
    fun betweenItsPointsADistancesLineStaysOnItsSide() {
        val drawn = linear(dimension.copy(offset = -6.0), to = Vec2(140.0, 110.0))
        val moved = SheetLayout.dragged(drawn, Vec2(150.0, 105.0))
        assertEquals(-6.0, moved.offset)
        assertEquals(30.0, moved.slide, 1e-9)
    }

    @Test
    fun aDiametersLeaderTurnsToWhereItsValueIsDragged() {
        val drawn = round(dimension)
        listOf(Vec2(70.0, 120.0), Vec2(130.0, 60.0), Vec2(112.0, 140.0)).forEach { to ->
            val moved = SheetLayout.dragged(drawn, to)
            assertNear(to, SheetLayout.valueAt(round(moved)))
        }
    }

    @Test
    fun aDraggedValueIsDrawnWhereItWasLeft() {
        val drawn = round(SheetLayout.dragged(round(dimension), Vec2(70.0, 120.0)))
        val texts = SheetLayout.dimensionMarks(drawn).filterIsInstance<dittocad.exchange.sheet.SheetMark.Text>()
        assertTrue(texts.single().at.x < 100.0, "the value stands left of the circle")
    }
}
