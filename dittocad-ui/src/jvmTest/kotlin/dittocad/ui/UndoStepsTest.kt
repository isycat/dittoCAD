package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.isycat.compose.ui.TitleBarTags
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Report 154: undo and redo name what they undo and redo, and list their steps to go back or forward through. */
@OptIn(ExperimentalTestApi::class)
class UndoStepsTest {
    private val plate = FeatureId("F1")

    @Test
    fun eachEditIsNamedForWhatItChanged() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.setParameter("hole", "6 mm")
        session.update(plate) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "25 mm")) }
        session.add("box", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "20 mm"))
        session.update(plate) { it.copy(suppressed = true) }
        session.update(plate) { it.copy(name = "base") }
        session.addPart()
        assertEquals(
            listOf(
                "Add part Part 2",
                "Rename plate to base",
                "Suppress plate",
                "Add box",
                "Set Distance of plate to 25 mm",
                "Set hole to 6 mm",
            ),
            session.undoSteps,
        )
        assertEquals(emptyList(), session.redoSteps)
    }

    @Test
    fun undoingSeveralStepsAtOnceAndRedoingThemComesBackToEachState() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val start = session.document
        session.setParameter("hole", "6 mm")
        val second = session.document
        session.setParameter("thickness", "30 mm")
        val third = session.document
        session.setParameter("hole", "4 mm")
        session.undo(2)
        assertEquals(second, session.document)
        assertEquals(listOf("Set thickness to 30 mm", "Set hole to 4 mm"), session.redoSteps)
        session.undo(5)
        assertEquals(start, session.document, "no further back than the first")
        session.redo(2)
        assertEquals(third, session.document)
        session.redo()
        assertEquals(listOf("Set hole to 4 mm", "Set thickness to 30 mm", "Set hole to 6 mm"), session.undoSteps)
        assertTrue(!session.canRedo)
    }

    @Test
    fun theTitleBarsUndoNamesItsStepAndItsListGoesBackSeveral() = runComposeUiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        val start = session.document
        session.setParameter("hole", "6 mm")
        session.setParameter("thickness", "30 mm")
        setContent { App(workspace) }
        onNodeWithContentDescription("Undo Set thickness to 30 mm (Ctrl+Z)").assertExists()
        onNodeWithTag(TitleBarTags.UNDO_STEPS).performClick()
        onNodeWithText("Set hole to 6 mm").assertExists()
        onNodeWithTag("${TitleBarTags.UNDO_STEPS}:1").performClick()
        waitForIdle()
        assertEquals(start, session.document, "the second step back undoes both")
        onNodeWithContentDescription("Redo Set hole to 6 mm (Ctrl+Y)").assertExists()
    }
}
