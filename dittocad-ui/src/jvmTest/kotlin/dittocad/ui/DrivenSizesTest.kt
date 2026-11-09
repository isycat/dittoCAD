package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals

/** The sizes a feature's definition drives, drawn where they are on the model and edited there. */
@OptIn(ExperimentalTestApi::class)
class DrivenSizesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val values = sample.evaluation.parameters.document

    // Looking from below and from above, as the default view does.
    private val below = Vec3(0.3, -0.5, -1.0)
    private val above = Vec3(0.3, -0.5, 1.0)

    @Test
    fun aRectangleSweptUpShowsItsWidthHeightAndDistanceAlongItsEdges() {
        val sizes = drivenSizes(sample.document.feature(FeatureId("F1")), values, below).associateBy { it.label }
        assertEquals(Annotation.Span(Vec3.ZERO, Vec3(70.0, 0.0, 0.0), -Vec3.Y, "70"), sizes.getValue(SizeField.WIDTH.label).annotation)
        assertEquals(Annotation.Span(Vec3.ZERO, Vec3(0.0, 40.0, 0.0), -Vec3.X, "40"), sizes.getValue(SizeField.HEIGHT.label).annotation)
        assertEquals(
            Annotation.Span(Vec3(70.0, 0.0, 0.0), Vec3(70.0, 0.0, 20.0), Vec3.X, "thickness = 20"),
            sizes.getValue(SizeField.DISTANCE.label).annotation,
            "a size an expression drives says which",
        )
        assertEquals("thickness", sizes.getValue(SizeField.DISTANCE.label).expression)
        val fromAbove = drivenSizes(sample.document.feature(FeatureId("F1")), values, above).associateBy { it.label }
        assertEquals(
            Annotation.Span(Vec3(0.0, 0.0, 20.0), Vec3(70.0, 0.0, 20.0), -Vec3.Y, "70"),
            fromAbove.getValue(SizeField.WIDTH.label).annotation,
            "seen from above, the profile's sizes are on the top",
        )
        assertEquals(sizes.getValue(SizeField.DISTANCE.label).annotation, fromAbove.getValue(SizeField.DISTANCE.label).annotation)
    }

    @Test
    fun aCircleSweptDownShowsItsRadiusAtItsCentreAndItsDistanceDownItsSide() {
        val sizes = drivenSizes(sample.document.feature(FeatureId("F3")), values, above).associateBy { it.label }
        assertEquals(
            Annotation.Radius(Vec3(70.0, 20.0, 30.0), Vec3(78.0, 20.0, 30.0), "hole = 8"),
            sizes.getValue(SizeField.RADIUS.label).annotation,
        )
        assertEquals(
            Annotation.Span(Vec3(78.0, 20.0, 30.0), Vec3(78.0, 20.0, -10.0), Vec3.X, "-40"),
            sizes.getValue(SizeField.DISTANCE.label).annotation,
        )
    }

    /** The number field opened on the model for [label], not the inspector's for the same number. */
    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    @Test
    fun aSizeIsEditedOnTheModelAndKeepsItsExpressionAsTyped() = runComposeUiTest {
        val workspace = Workspace(sample)
        setContent { App(workspace) }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        onNodeWithTag("$DRIVEN_SIZE:Width").performClick()
        onModel("Width").performTextReplacement("thickness * 4")
        onModel("Width").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val profile = (sample.document.feature(FeatureId("F1")).definition as FeatureDefinition.Extrude).profile
        assertEquals(ProfileDefinition.Rectangle("thickness * 4", "40 mm"), profile)
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("30 deg")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertExists()
        onModel("Distance").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals(
            "thickness",
            (sample.document.feature(FeatureId("F1")).definition as FeatureDefinition.Extrude).distance,
            "an angle is not a length",
        )
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("25")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(
            "25 mm",
            (sample.document.feature(FeatureId("F1")).definition as FeatureDefinition.Extrude).distance,
            "a bare number is a length in millimetres, kept with its unit written out",
        )
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("thickness + 5")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(
            "thickness + 5 mm",
            (sample.document.feature(FeatureId("F1")).definition as FeatureDefinition.Extrude).distance,
            "a bare number added to a length is a length in millimetres too",
        )
    }
}
