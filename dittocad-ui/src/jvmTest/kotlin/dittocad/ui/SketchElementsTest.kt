package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurveId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An open sketch's elements listed in the elements panel, picked there as in the drawing, off-screen. */
@OptIn(ExperimentalTestApi::class)
class SketchElementsTest {
    @Test
    fun aPickInTheDrawingScrollsToTheCurveAndTheArrowsWalkAndFoldItsSketch() = uiTest {
        val session = Session(Part(), "circles")
        session.newSketch()
        val sketch = FeatureId("F1")
        session.editSketch(sketch) { drawing ->
            (1..80).fold(drawing) { made, i ->
                val x = i * 5.0
                made.withCircle(Placed.Free(Vec2(x, 0.0)), Vec2(x + 1.0, 0.0))
            }
        }
        val circles = sketchOf(session, sketch)!!.curves.map { SketchItem.Curve(it.id) }
        setContent { Column { ElementsContent(session) } }
        waitForIdle()
        val mode = session.view.sketch
        val rows = session.view.shownRows
        mode.pick(circles[50], adding = false)
        waitForIdle()
        onNodeWithTag("$SKETCH_ELEMENT_ROW:${circles[50]}").assertIsDisplayed()
        assertEquals(setOf(ListRow.OfLine(sketch, circles[50], 1).key), rows.order.chosen(session.view))
        session.stepRow(1)
        session.stepRow(1)
        session.stepRow(-1)
        assertEquals(circles[51], mode.picked.single())
        assertTrue(session.crossRow(into = false))
        waitForIdle()
        assertTrue(mode.picked.isEmpty())
        assertEquals(Selection.Feature(sketch), session.view.selection)
        assertEquals(sketch, mode.feature)
        assertEquals(true, session.view.folds.folded[ListRow.OfVolume(sketch, 0).key])
        assertTrue(session.crossRow(into = true))
        waitForIdle()
        assertTrue(session.crossRow(into = true))
        assertEquals(circles.first(), mode.picked.single())
    }

    @Test
    fun aStepReadsOneRowAndAShiftPickKeepsItsAnchorInAnyLengthOfSketch() {
        for (size in listOf(10, 1_000)) {
            val session = Session(Part(), "lines")
            session.newSketch()
            val sketch = FeatureId("F1")
            val rows = List(size) { ListRow.OfLine(sketch, SketchItem.Curve(SketchCurveId("C$it")), 1) }
            session.view.shownRows.order = RowOrder(rows)
            session.chooseRow(rows[size - 5])
            PanelWork.by.clear()
            session.stepRow(1)
            assertEquals(1, PanelWork.by[ROW_LOOKUP])
            assertEquals(null, PanelWork.by[LISTED])
            session.pickLine(rows.last(), ranging = true, toggling = false)
            assertEquals(rows.takeLast(4).map { it.item }, session.view.sketch.picked)
            session.pickLine(rows[size - 2], ranging = false, toggling = true)
            assertEquals(listOf(size - 4, size - 3, size - 1).map { rows[it].item }, session.view.sketch.picked)
        }
    }

    @Test
    fun anOpenSketchListsTheCircleOnceAndAClickPicksIt() = uiTest {
        val session = Session(Part(), "bracket")
        session.newSketch()
        val sketch = FeatureId("F1")
        session.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        val circle = sketchOf(session, sketch)!!.curves.single()
        session.editSketch(sketch) { it.constrained(SketchConstraint.Radius(circle.id, "5 mm")) }
        setContent { Column { ElementsContent(session) } }
        val radius = sketchOf(session, sketch)!!.constraints.last { it is SketchConstraint.Radius }
        onNodeWithText(drawn("Radius 5 mm of circle R 5 mm")).assertDoesNotExist()
        assertEquals(ConstraintKind.DIMENSION, kindOf(radius))
        onNodeWithTag("$SKETCH_ELEMENT_ROW:${SketchItem.Curve(circle.id)}").performClick()
        waitForIdle()
        assertEquals(listOf<SketchItem>(SketchItem.Curve(circle.id)), session.view.sketch.picked, "the circle's row picks the circle")
    }
}
