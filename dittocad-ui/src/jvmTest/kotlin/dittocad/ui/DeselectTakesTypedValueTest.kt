package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A size opened to type, by Enter or a tap on its handle, ends as every edit does: clicking off onto empty space takes
 * what was typed and closes it, as picking nothing does; Escape puts the model back as it stood.
 */
@OptIn(ExperimentalTestApi::class)
class DeselectTakesTypedValueTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first,
        "block",
    )

    private fun height() = session.evaluation.solids.getValue(BodyId("F1")).vertices.maxOf { it.position.z }

    private fun ComposeUiTest.openTopAndType(value: String) {
        val top = session.view.shown.faces.single { it.face.surface is Plane && it.face.name.value == "F1.top" }
        session.view.select(Selection.Faces(listOf(top)))
        waitForIdle()
        Workspace(session).runKeys("Enter")
        waitForIdle()
        // Its key ends the wait for a click on the model; the text comes apart from it, as from the system.
        onNode(isFocused()).performKeyInput { pressKey(Key.Five) }
        onNode(isFocused()).performTextReplacement(value)
        waitForIdle()
    }

    private fun ComposeUiTest.clickOff() {
        val view = onNodeWithContentDescription("model view")
        // A click of its own, not a double click.
        mainClock.advanceTimeBy(CLICKS_APART)
        val corner = Offset(4f, view.fetchSemanticsNode().size.height - 4f)
        view.performMouseInput { moveTo(corner) }
        waitForIdle()
        view.performMouseInput { click(corner) }
        waitForIdle()
    }

    @Test
    fun clickingOffOntoEmptySpaceTakesWhatWasTyped() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        openTopAndType("5")
        clickOff()
        assertNull(session.view.editingSize, "the size is closed")
        assertEquals(5.0, height(), 1e-6, "the block stands as high as typed")
        assertTrue(session.undoSteps.isNotEmpty(), "kept, as a step to undo")
        clickOff()
        assertEquals(Selection.Empty, session.view.selection, "a click off again picks nothing")
        assertEquals(5.0, height(), 1e-6, "and keeps it")
    }

    @Test
    fun pickingNothingTakesWhatWasTyped() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        openTopAndType("5")
        session.view.select(Selection.Empty)
        waitForIdle()
        assertNull(session.view.editingSize, "the size is closed")
        assertEquals(5.0, height(), 1e-6, "the block stands as high as typed")
    }

    @Test
    fun escapePutsTheModelBack() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val before = session.document
        openTopAndType("5")
        onRoot().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(session.view.editingSize, "the size is closed")
        assertEquals(before, session.document, "the model stands as it did")
    }
}
