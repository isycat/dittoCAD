package dittocad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/** A feature that fails is shown where it failed, and the model stays drawn and editable around it. */
@OptIn(ExperimentalTestApi::class)
class FailuresTest {
    @Test
    fun aFailureIsMarkedWhereItHappenedAndAClickSelectsTheFeature() = runComposeUiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val stray = FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("10 mm", "10 mm"),
            "10 mm",
            origin = listOf("0 mm", "0 mm", "60 mm"),
            operation = ExtrudeOperation.Join(),
        )
        sample.add("stray boss", stray)
        sample.view.select(Selection.Empty)
        val problem = sample.evaluation.problems.single()
        assertEquals("the join meets no body to join to", problem.message)
        assertEquals(listOf(Vec3(5.0, 5.0, 65.0)), problem.at, "where the join stands, for the marker")
        assertEquals(2, sample.evaluation.bodies.size, "the plate and the block are evaluated as before")
        setContent { App(Workspace(sample)) }
        onNodeWithTag(FAILURE_MARKER).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(Selection.Feature(FeatureId("F4")), sample.view.selection)
    }
}
