package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec2
import dittocad.model.document.EquationCurve
import dittocad.model.document.EquationForm
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** An equation curve added from its command, drawn from its formula, and its formula written over in the inspector. */
@OptIn(ExperimentalTestApi::class)
class EquationCurveCommandTest {
    private val part = Session(Part(), "wave")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun curve() = assertIs<EquationCurve>(definition().curves.single())

    @Test
    fun theCommandAddsAWavePickedAndDrawnFromItsFormula() {
        assertFalse(workspace.available(SketchCommands.EQUATION_CURVE), "not outside a sketch")
        part.newSketch()
        assertTrue(workspace.runCommand(SketchCommands.EQUATION_CURVE))
        val curve = curve()
        assertEquals(listOf(SketchItem.Curve(curve.id)), part.view.sketch.picked, "picked, for its formula to be written")
        val drawn = curvePoints(curve, solved())
        assertTrue(drawn.size > 32, "drawn along its trace, ${drawn.size} points")
        drawn.forEach { assertTrue(abs(it.y - 5 * sin(it.x / 5)) <= 1e-9, "on the wave: $it") }
        assertEquals(Vec2(40.0, 5 * sin(8.0)).let { it.x to it.y }, solved().geometry.points.getValue(curve.end).let { it.x to it.y })
        assertEquals("Curve y = 5 mm * sin(x / 5 mm)", SketchNames(definition(), solved()).curve(curve.id))
        assertEquals(emptyList(), part.evaluation.problems)
    }

    @Test
    fun itsFormulaIsWrittenOverInTheInspector() = uiTest {
        part.newSketch()
        assertTrue(workspace.runCommand(SketchCommands.EQUATION_CURVE))
        setContent { DittoScreen(workspace) }
        typedIn(hasTestTag("$NUMBER_FIELD:y")).performTextReplacement("x * x / 40 mm")
        typedIn(hasTestTag("$NUMBER_FIELD:y")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(EquationForm.OfX("x * x / 40 mm"), curve().form)
        val end = solved().geometry.points.getValue(curve().end)
        assertTrue(abs(end.x - 40.0) <= 1e-9 && abs(end.y - 40.0) <= 1e-9, "its end follows the formula: $end")
        assertEquals(emptyList(), part.evaluation.problems)
    }
}
