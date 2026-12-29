package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A value typed shows live; Escape puts it back and leaves nothing to undo, Enter keeps it as one step. */
@OptIn(ExperimentalTestApi::class)
class LiveValueEscapeTest {
    private val session =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first, "block")
    private val block = FeatureId("F1")

    private fun distance() = (session.part.feature(block).definition as ExtrudeFeature).distance

    private fun ComposeUiTest.types(text: String) {
        numberField("Distance").performTextReplacement(text)
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }

    private fun ComposeUiTest.presses(key: Key) {
        numberText("Distance").performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun open(then: ComposeUiTest.() -> Unit) = uiTest {
        session.view.select(Selection.Feature(block))
        setContent { DittoScreen(Workspace(session)) }
        waitForIdle()
        then()
    }

    @Test
    fun escapeAfterAValueTakenLiveLeavesNothingToUndo() = open {
        types("30 mm")
        assertEquals("30 mm", distance(), "taken live")
        presses(Key.Escape)
        assertEquals("20 mm", distance(), "put back")
        assertFalse(session.canUndo, "no step of it is left")
    }

    @Test
    fun enterKeepsWhatWasTypedAsAStep() = open {
        types("30 mm")
        presses(Key.Enter)
        assertEquals("30 mm", distance())
        assertTrue(session.canUndo)
        session.undo()
        assertEquals("20 mm", distance(), "one step")
    }
}
