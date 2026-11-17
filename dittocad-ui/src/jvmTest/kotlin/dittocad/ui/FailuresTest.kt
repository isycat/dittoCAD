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
        // Fillets far larger than the plate, meeting at a corner, leave nothing of it.
        val edges = listOf("F1.side0", "F1.side3").map { EdgeReference(FaceReference(it), FaceReference("F1.top")) }
        // Written so, not made by a command, which would not keep it (report 308).
        sample.change(sample.part.adding("round over", BlendFeature(edges, "300 mm")).first)
        sample.view.select(Selection.Empty)
        val problem = sample.evaluation.problems.single()
        assertTrue("leaves nothing of the volume" in problem.message, problem.message)
        assertTrue(problem.at.isNotEmpty(), "an edge of them, for the marker")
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

    @Test
    fun aPickWorksOutNoFailureAgain() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val edges = listOf("F1.side0", "F1.side3").map { EdgeReference(FaceReference(it), FaceReference("F1.top")) }
        sample.change(sample.part.adding("round over", BlendFeature(edges, "300 mm")).first)
        setContent { App(Workspace(sample)) }
        waitForIdle()
        val before = sample.failuresWorkedOut
        // Picking about the model, as a user looks it over: the failure stays what it was, and is not worked out again.
        sample.scene.faces.take(PICKS).forEach { face ->
            sample.view.select(face)
            waitForIdle()
        }
        assertEquals(before, sample.failuresWorkedOut, "the failures worked out again over $PICKS picks")
        onAllNodesWithTag(FAILURE_MARKER).assertCountEquals(1)
    }
}

// Faces picked one after another.
private const val PICKS = 5
