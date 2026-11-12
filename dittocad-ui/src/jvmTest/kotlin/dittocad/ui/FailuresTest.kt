package dittocad.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import dittocad.model.document.BlendFeature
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
    fun aFailureIsMarkedWhereItHappenedAndAClickSelectsTheFeature() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        // Fillets larger than the plate is thick, meeting at a corner, run past the edges beside their own.
        val edges = listOf("F1.side0", "F1.side3").map { EdgeReference(FaceReference(it), FaceReference("F1.top")) }
        // Written so, not made by a command, which would not keep it (report 308).
        sample.change(sample.part.adding("round over", BlendFeature(edges, "30 mm")).first)
        sample.view.select(Selection.Empty)
        val problem = sample.evaluation.problems.single()
        assertTrue("too large for these edges" in problem.message, problem.message)
        assertTrue(problem.at.isNotEmpty(), "where it runs past them, for the marker")
        assertEquals(2, sample.evaluation.bodies.size, "the plate and the block are evaluated as before")
        setContent { App(Workspace(sample)) }
        val markers = onAllNodesWithTag(FAILURE_MARKER)
        markers.assertCountEquals(1)
        markers[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(Selection.Feature(FeatureId("F4")), sample.view.selection)
        // Picked, its card opens by its marker, as in the inspector: what failed, why, and its fixes to click.
        onAllNodesWithTag(FAILURE_CARD).assertCountEquals(2)
        onAllNodesWithTag("Suppress round over")[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(emptyList(), sample.evaluation.problems, "suppressed by its fix")
    }
}
