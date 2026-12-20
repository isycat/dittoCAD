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
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** One edit of a size on the model is one undo (regression case 155). */
@OptIn(ExperimentalTestApi::class)
class SizeUndoTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)

    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    @Test
    fun aSizeTypedOnTheModelAndEnteredIsUndoneByOneUndo() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        val before = sample.part
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("25")
        onModel("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("25 mm", (sample.part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance, "the distance's own")
        sample.undo()
        assertEquals(before, sample.part)
        assertFalse(sample.canUndo, "the size's edit was the only one")
    }

    @Test
    fun aChangeThatChangesNothingIsNoEdit() {
        sample.change(sample.part)
        assertFalse(sample.canUndo)
    }
}
