package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import kotlin.test.Test
import kotlin.test.assertEquals

/** An open sketch's elements listed in the elements panel, picked there as in the drawing, off-screen. */
@OptIn(ExperimentalTestApi::class)
class SketchElementsTest {
    @Test
    fun anOpenSketchListsItsCurvesAndConstraintsAndAClickPicksOne() = runComposeUiTest {
        val session = Session(Part(), "bracket")
        session.newSketch()
        val sketch = FeatureId("F1")
        session.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(5.0, 0.0)) }
        val circle = sketchOf(session, sketch)!!.curves.single()
        session.editSketch(sketch) { it.constrained(SketchConstraint.Radius(circle.id, "5 mm")) }
        setContent { Column { SketchElementRows(session, sketch, 0.dp) } }
        val radius = sketchOf(session, sketch)!!.constraints.last { it is SketchConstraint.Radius }
        onNodeWithText("Radius 5 mm of circle R 5 mm").assertExists("the radius is named by what it holds")
        assertEquals(ConstraintKind.DIMENSION, kindOf(radius))
        onNodeWithTag("$SKETCH_ELEMENT_ROW:${SketchItem.Curve(circle.id)}").performClick()
        waitForIdle()
        assertEquals(listOf<SketchItem>(SketchItem.Curve(circle.id)), session.view.sketch.picked, "the circle's row picks the circle")
    }
}
