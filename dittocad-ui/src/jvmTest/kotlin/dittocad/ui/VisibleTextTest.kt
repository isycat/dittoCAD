package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.numbers.floatingPointArtifacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every text the window shows is free of floating-point artifacts: in the state the snapshot draws (the hole's wall
 * selected, its sizes on the model), with an extrusion's driven sizes on the model, with a program's controls open, and
 * a sketch's sizes.
 */
@OptIn(ExperimentalTestApi::class)
class VisibleTextTest {
    @Test
    fun theWindowShowsNoFloatingPointArtifact() = runComposeUiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        selectHoleWall(sample)
        setContent { App(Workspace(sample)) }
        val shown = {
            waitForIdle()
            onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text) +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
        }
        val asSnapshot = shown() + annotationsOf(sample).map { it.text }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        val withSizes = shown()
        sample.view.select(Selection.Feature(FeatureId("F2")))
        val withControls = shown()
        (asSnapshot + withSizes + withControls).forEach { assertEquals(emptyList(), floatingPointArtifacts(it), it) }
        assertTrue("R 8" in asSnapshot && "20" in asSnapshot, "the wall's radius and height are drawn: $asSnapshot")
        assertTrue("thickness = 20" in withSizes && "70" in withSizes, "the plate's sizes are drawn: $withSizes")
        assertTrue("40 mm" in withControls, "the block's size control shows its value: $withControls")
    }

    @Test
    fun aSketchsSizesReadWithoutFloatingPointArtifacts() {
        val (withStart, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (withEnd, end) = withStart.addingPoint(30.0, 0.0)
        val (withLine, _) = withEnd.addingCurve { SketchCurve.Line(it, start, end) }
        val (withCentre, centre) = withLine.addingPoint(50.0, 10.0)
        val (withCircle, circle) = withCentre.addingCurve { SketchCurve.Circle(it, centre, 5.0) }
        val sketch = withCircle
            .constrained(SketchConstraint.Distance(start, end, "width / 3"))
            .constrained(SketchConstraint.Radius(circle, "0.1 mm + 0.2 mm"))
        val part = Session(Part().withParameter("width", "20 mm").adding("sketch", SketchFeature(sketch)).first, "sketch")
        val solved = part.evaluation.sketches.getValue(FeatureId("F1"))
        val labels = sketchSizes(sketch, solved, part.evaluation.parameters.inScope).map { it.second.annotation.text }
        labels.forEach { assertEquals(emptyList(), floatingPointArtifacts(it), it) }
        assertEquals(listOf("width / 3 = 6.6667", "R 0.1 mm + 0.2 mm = 0.3"), labels)
    }
}
