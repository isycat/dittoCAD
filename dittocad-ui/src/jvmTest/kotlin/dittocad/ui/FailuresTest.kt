package dittocad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A feature that fails is shown where it failed, and the model stays drawn and editable around it. */
@OptIn(ExperimentalTestApi::class)
class FailuresTest {
    @Test
    fun aFailureIsMarkedWhereItHappenedAndAClickSelectsTheFeature() = runComposeUiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        // A fillet larger than the plate is thick runs past the edges beside its own.
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        sample.add("round over", FeatureDefinition.Blend(listOf(edge), "30 mm"))
        sample.view.select(Selection.Empty)
        val problem = sample.evaluation.problems.single()
        assertTrue("too large for these edges" in problem.message, problem.message)
        assertTrue(problem.at.isNotEmpty(), "where it runs past them, for the marker")
        assertEquals(2, sample.evaluation.bodies.size, "the plate and the block are evaluated as before")
        setContent { App(Workspace(sample)) }
        val markers = onAllNodesWithTag(FAILURE_MARKER)
        markers.assertCountEquals(problem.at.size)
        markers[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(Selection.Feature(FeatureId("F4")), sample.view.selection)
    }
}
