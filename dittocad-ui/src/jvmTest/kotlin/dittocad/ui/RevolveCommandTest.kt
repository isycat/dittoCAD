package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sketch revolved from its sweeps: about the line picked in it, or else its own y axis; the angle set in the inspector. */
@OptIn(ExperimentalTestApi::class)
class RevolveCommandTest {
    private val sides: List<SketchCurveId>
    private val session: Session
    private val sketch = FeatureId("F1")

    init {
        var drawn = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 30.0, 0.0 to 30.0).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        sides = corners.indices.map { i ->
            drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.also { drawn = it.first }.second
        }
        session = Session(Part().adding("profile", SketchFeature(drawn)).first, "turned")
    }

    private val workspace = Workspace(session)

    private fun revolve() = (session.part.features.last().definition as RevolveFeature)

    @Test
    fun theLinePickedInTheSketchIsTheAxisAndTheAngleIsSetInTheInspector() = runComposeUiTest {
        session.view.sketch.open(sketch)
        session.view.sketch.pick(SketchItem.Curve(sides[3]), adding = false)
        workspace.runCommand(SketchCommands.REVOLVE)
        assertEquals(
            RevolveFeature(ProfileDefinition.Sketched(sketch), RevolveAxis.Line(sides[3]), "360 deg", Operation.NewBody),
            revolve(),
        )
        assertEquals("revolve", kindOf(session.part.features.last()))
        assertEquals(emptyList(), session.evaluation.problems, "a cylinder, turned about its own side")
        setContent { App(workspace) }
        onNode(inInspector("Angle")).performTextReplacement("90")
        onNode(inInspector("Angle")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("90 deg", revolve().angle, "a bare number is an angle in degrees")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun withNoLinePickedItTurnsAboutTheSketchsYAxis() {
        session.view.select(Selection.Feature(sketch))
        workspace.runCommand(SketchCommands.REVOLVE)
        assertEquals(RevolveAxis.OfSketch(SketchDirection.Y), revolve().axis)
    }
}

/** The inspector's field [label], not the one open for it on the model. */
private fun inInspector(label: String) = androidx.compose.ui.test.hasTestTag("$NUMBER_FIELD:$label") and
    !androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(SIZE_EDITOR))
