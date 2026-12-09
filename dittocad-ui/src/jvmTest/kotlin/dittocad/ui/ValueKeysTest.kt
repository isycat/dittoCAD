package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every kind of value field keeps one rule (owner report 240): Enter takes what is typed, Escape puts the value back. */
@OptIn(ExperimentalTestApi::class)
class ValueKeysTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
    private val plate = FeatureId("F1")

    private fun SemanticsNodeInteraction.press(key: Key) = performKeyInput { pressKey(key) }

    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    private fun distance() = (sample.part.feature(plate).definition as ExtrudeFeature).distance

    @Test
    fun aNumberFieldInTheInspectorTakesOnEnterAndPutsBackOnEscape() = uiTest {
        sample.view.select(Selection.Part(sample.active))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val field = onNodeWithTag("$NUMBER_FIELD:thickness")
        field.performTextReplacement("25")
        field.press(Key.Escape)
        waitForIdle()
        assertEquals("20 mm", sample.part.parameters.single { it.name == "thickness" }.expression, "Escape takes nothing")
        field.assert(hasText("20 mm"))
        field.performTextReplacement("25")
        field.press(Key.Enter)
        waitForIdle()
        assertEquals("25 mm", sample.part.parameters.single { it.name == "thickness" }.expression, "Enter takes it")
    }

    @Test
    fun enterTakesTheValueAndLeavesTheField() = uiTest {
        sample.view.select(Selection.Part(sample.active))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val field = onNodeWithTag("$NUMBER_FIELD:thickness")
        field.performTextReplacement("25 mm")
        field.assertIsFocused()
        field.press(Key.Enter)
        waitForIdle()
        assertEquals("25 mm", sample.part.parameters.single { it.name == "thickness" }.expression)
        // The keyboard goes back to the viewport: no field is left holding keys (owner, 2026-12-02).
        field.assertIsNotFocused()
    }

    /**
     * A value set from elsewhere while its box has the keyboard, as a fix's size found is, is shown whole, unit and all:
     * the box held at the width of the value before cut "1.466 mm" to "1.46" (owner, 2026-12-02).
     */
    @Test
    fun aLongerValueSetFromElsewhereIsShownWhole() = uiTest {
        sample.view.select(Selection.Part(sample.active))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val field = onNodeWithTag("$NUMBER_FIELD:thickness")
        field.performClick()
        field.assertIsFocused()
        runOnIdle { sample.change(sample.part.withParameter("thickness", "21.46625 mm")) }
        waitForIdle()
        field.assert(hasText("21.46625 mm"))
        val laid = mutableListOf<TextLayoutResult>()
        field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        val text = laid.single().size.width
        val box = field.fetchSemanticsNode().size.width
        assertTrue(text <= box, "the value's text, $text px wide, fits its box, $box px wide")
    }

    @Test
    fun theSizeEditorOnTheModelTakesOnEnterAndClosesWithNothingTakenOnEscape() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        sample.view.select(Selection.Feature(plate))
        val before = sample.part
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("25")
        onModel("Distance").press(Key.Escape)
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals(before, sample.part, "Escape puts it back: nothing is taken as the editor closes")
        onNodeWithTag("$DRIVEN_SIZE:Distance").performClick()
        onModel("Distance").performTextReplacement("25")
        onModel("Distance").press(Key.Enter)
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals("25 mm", distance(), "Enter takes it and closes the editor")
        onNodeWithTag(APP_ROOT).assertIsFocused()
    }

    @Test
    fun aNameFieldTakesOnEnterAndPutsBackOnEscape() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        sample.view.select(Selection.Feature(plate))
        waitForIdle()
        val inspector = hasAnyAncestor(hasTestTag("$PANEL:${Panel.INSPECTOR.title}"))
        onNode(hasSetTextAction() and hasText("plate") and inspector).performTextReplacement("base")
        onNode(hasSetTextAction() and hasText("base") and inspector).press(Key.Escape)
        waitForIdle()
        assertEquals("plate", sample.part.feature(plate).name)
        onNode(hasSetTextAction() and hasText("plate") and inspector).performTextReplacement("base")
        onNode(hasSetTextAction() and hasText("base") and inspector).press(Key.Enter)
        assertEquals("base", sample.part.feature(plate).name)
    }

    @Test
    fun aNewParametersRowAddsOnEnterAndIsGivenUpOnEscape() = uiTest {
        sample.view.select(Selection.Part(sample.active))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val before = sample.part.parameters
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(NEW_PARAMETER_NAME).performTextInput("width")
        onNodeWithTag(NEW_PARAMETER_NAME).press(Key.Escape)
        waitForIdle()
        onNodeWithTag(NEW_PARAMETER_NAME).assertDoesNotExist()
        assertEquals(before, sample.part.parameters, "nothing added")
    }

    @Test
    fun aFoldedPointsValueTakesOnEnterAndPutsBackOnEscape() = uiTest {
        val hole = FeatureId("F3")
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val origin = { (sample.part.feature(hole).definition as ExtrudeFeature).origin.first() }
        val before = origin()
        val x = onNodeWithTag("$XYZ_FIELD:$LOCATION_ROW:x")
        x.performTextReplacement("72")
        x.press(Key.Escape)
        waitForIdle()
        assertEquals(before, origin(), "Escape takes nothing")
        x.performTextReplacement("72")
        x.press(Key.Enter)
        waitForIdle()
        assertEquals("72 mm", origin())
    }

    @Test
    fun aRowRenamedInPlaceTakesOnEnterAndKeepsItsNameOnEscape() = uiTest {
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        sample.view.select(Selection.Feature(plate))
        waitForIdle()
        workspace.runKeys("F2")
        waitForIdle()
        onNodeWithTag(ROW_RENAME).performTextInput("base")
        onNodeWithTag(ROW_RENAME).press(Key.Escape)
        waitForIdle()
        assertEquals("plate", sample.part.feature(plate).name)
        workspace.runKeys("F2")
        waitForIdle()
        onNodeWithTag(ROW_RENAME).performTextInput("base")
        onNodeWithTag(ROW_RENAME).press(Key.Enter)
        assertEquals("base", sample.part.feature(plate).name)
        waitForIdle()
        onNodeWithTag(APP_ROOT).assertIsFocused()
    }
}
