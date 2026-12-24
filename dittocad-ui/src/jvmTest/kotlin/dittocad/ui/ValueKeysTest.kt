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

/** Every kind of value field keeps one rule (regression case 240): Enter takes what is typed, Escape puts the value back. */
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

    /** Clicked, a value is selected but for its unit: typed whole, a letter at a time, its own unit takes that one's place. */
    @Test
    fun aUnitTypedTakesThePlaceOfTheOneShown() = uiTest {
        sample.view.select(Selection.Part(sample.active))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val field = onNodeWithTag("$NUMBER_FIELD:thickness")
        fun thickness() = sample.part.parameters.single { it.name == "thickness" }.expression
        listOf("25 mm" to "25 mm", "2.5cm" to "2.5cm", "1 in" to "1 in", "26" to "26 in").forEach { (typed, taken) ->
            field.performClick()
            waitForIdle()
            typed.forEach {
                field.performTextInput(it.toString())
                waitForIdle()
            }
            field.press(Key.Enter)
            waitForIdle()
            assertEquals(taken, thickness(), "$typed typed")
        }
    }

    @Test
    fun onlyAUnitTypedAfterANumberTakesThePlaceOfTheOneShown() {
        fun after(typed: String, shown: String) = (typed + shown).let { all ->
            unitTypedOver(all, typed.length)?.let { all.removeRange(it.min, it.max) } ?: all
        }
        assertEquals("25 mm", after("25 mm", " mm"))
        assertEquals("-2.5cm", after("-2.5cm", " mm"))
        assertEquals("(a + 2) * 3 in", after("(a + 2) * 3 in", " mm"))
        assertEquals("(1 + 2) cm", after("(1 + 2) cm", " mm"))
        assertEquals("45°", after("45°", " deg"))
        assertEquals("50%", after("50%", "%"))
        assertEquals("ffffff", after("#", "#ffffff").removePrefix("#"), "a colour's hash typed again")
        listOf("25", "25 ", "2 * hole", "part2m", "wall_1in", "2 * room").forEach { typed ->
            assertEquals("$typed mm", after(typed, " mm"), "$typed keeps the unit shown")
        }
        assertEquals("5 mm + 3 mm", after("5 mm", " + 3 mm"), "a unit within a sum")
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
        // The keyboard goes back to the viewport: no field is left holding keys.
        field.assertIsNotFocused()
    }

    /**
     * A value set from elsewhere while its box has the keyboard, as a fix's size found is, is shown whole, unit and all:
     * the box held at the width of the value before cut "1.466 mm" to "1.46".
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
