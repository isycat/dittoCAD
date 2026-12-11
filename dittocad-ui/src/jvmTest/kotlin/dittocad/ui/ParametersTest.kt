package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Parameter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The part's parameters, as the inspector shows them with the part selected, driven as a user would. */
@OptIn(ExperimentalTestApi::class)
class ParametersTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE).also { it.view.select(Selection.Part(it.active)) }

    @Test
    fun plusOpensANameAndAValueAndABareNumberIsAMillimetreLength() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag(NEW_PARAMETER_NAME).assertDoesNotExist()
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(NEW_PARAMETER_NAME).assertIsFocused()
        onNodeWithTag(NEW_PARAMETER_NAME).performTextInput("width")
        onNodeWithTag(NEW_PARAMETER_NAME).performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag(NEW_PARAMETER_VALUE).assertIsFocused()
        onNodeWithTag(NEW_PARAMETER_VALUE).performTextInput("40")
        onNodeWithText(drawn("= 40 mm")).assertExists()
        onNodeWithTag(NEW_PARAMETER_VALUE).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(Parameter("width", "40 mm"), session.part.parameters.last())
        onNodeWithTag("$PARAMETER_ROW:width").assertExists()
        onNodeWithTag(NEW_PARAMETER_NAME).assertDoesNotExist()
    }

    @Test
    fun theUnitChipMakesABareNumberAnAngleOrAPlainNumber() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(NEW_PARAMETER_NAME).performTextInput("tilt")
        onNodeWithTag(UNIT_CHIP).performClick()
        onNodeWithTag(NEW_PARAMETER_VALUE).performTextInput("15")
        onNodeWithTag(NEW_PARAMETER_VALUE).performKeyInput { pressKey(Key.Enter) }
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(NEW_PARAMETER_NAME).performTextInput("count")
        onNodeWithTag(UNIT_CHIP).performClick()
        onNodeWithTag(UNIT_CHIP).performClick()
        onNodeWithTag(NEW_PARAMETER_VALUE).performTextInput("4")
        onNodeWithTag(NEW_PARAMETER_VALUE).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf(Parameter("tilt", "15 deg"), Parameter("count", "4")), session.part.parameters.takeLast(2))
    }

    @Test
    fun aNameTakesOnlyWhatANameMayHoldAndOneAlreadyTakenIsRefused() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val before = session.part.parameters
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(NEW_PARAMETER_NAME).performTextInput("2 wall width!")
        onNodeWithText("wall_width").assertExists()
        onNodeWithTag(NEW_PARAMETER_NAME).performTextReplacement("thickness")
        onNodeWithText("thickness is already a parameter").assertExists()
        onNodeWithTag(NEW_PARAMETER_VALUE).performTextInput("3")
        onNodeWithTag(NEW_PARAMETER_VALUE).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(before, session.part.parameters, "nothing is added")
        onNodeWithTag(NEW_PARAMETER_VALUE).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(NEW_PARAMETER_NAME).assertDoesNotExist()
        assertEquals(before, session.part.parameters, "Escape adds nothing")
    }

    @Test
    fun aNewRowLeftWithNothingInItGoesAway() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(NEW_PARAMETER_NAME).assertIsFocused()
        onNodeWithTag("$NUMBER_FIELD:thickness").performClick()
        waitForIdle()
        onNodeWithTag(NEW_PARAMETER_NAME).assertDoesNotExist()
    }

    @Test
    fun aParameterIsEditedInItsRowKeepsItsDimensionAndIsRemovedFromTheButtonUnderThePointer() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$NUMBER_FIELD:thickness").performTextReplacement("25")
        onNodeWithTag("$NUMBER_FIELD:thickness").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("25 mm", session.part.parameters.first { it.name == "thickness" }.expression)
        onNodeWithContentDescription("Remove hole").assertDoesNotExist()
        onNodeWithTag("$PARAMETER_ROW:hole").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Remove hole").performClick()
        waitForIdle()
        assertTrue(session.part.parameters.none { it.name == "hole" })
    }

    @Test
    fun aParameterIsResolvedToTheNumberItIsExactlyFromTheButtonUnderThePointer() = uiTest {
        session.setParameter("third", "1 in / 3")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithText(drawn("= 8.4667 mm")).assertExists()
        onNodeWithTag("$PARAMETER_ROW:thickness").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Remove thickness").assertExists()
        onNodeWithContentDescription("Resolve thickness").assertDoesNotExist()
        onNodeWithTag("$PARAMETER_ROW:third").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Resolve third").performClick()
        waitForIdle()
        assertEquals("8.46666666666667 mm", session.part.parameters.first { it.name == "third" }.expression)
        session.undo()
        assertEquals("1 in / 3", session.part.parameters.first { it.name == "third" }.expression, "undone as any edit")
    }

    @Test
    fun ctrlEnterOnAParametersNameInAValueGoesToThatParameter() = uiTest {
        session.view.select(Selection.Feature(dittocad.model.document.FeatureId("F3")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$NUMBER_FIELD:Radius").performClick()
        onNodeWithTag("$NUMBER_FIELD:Radius").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        waitForIdle()
        assertEquals(Selection.Part(session.active), session.view.selection, "the part's parameters show")
        onNodeWithTag("$NUMBER_FIELD:hole").assertIsFocused()
    }

    @Test
    fun focusingAValueSelectsItButItsUnit() = uiTest {
        assertEquals(androidx.compose.ui.text.TextRange(0, 2), valueRange("18 mm"))
        assertEquals(androidx.compose.ui.text.TextRange(0, 13), valueRange("thickness + 2 mm"))
        assertEquals(androidx.compose.ui.text.TextRange(0, 4), valueRange("hole"))
        assertEquals(androidx.compose.ui.text.TextRange(0, 2), valueRange("60%"), "a percent sign is a unit")
        assertEquals(androidx.compose.ui.text.TextRange(1, 7), valueRange("#7673c6"), "and a colour's hash")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$NUMBER_FIELD:thickness").performClick()
        waitForIdle()
        val field = onNodeWithTag("$NUMBER_FIELD:thickness").fetchSemanticsNode().config
        assertEquals(
            androidx.compose.ui.text.TextRange(0, 2),
            field[androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange],
            "20 of 20 mm",
        )
    }

    @Test
    fun aParametersNameSelectedInAValueOffersAGoButtonToIt() = uiTest {
        session.view.select(Selection.Feature(dittocad.model.document.FeatureId("F3")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$NUMBER_FIELD:Radius").performClick()
        waitForIdle()
        // "hole" is all the field holds and it is selected on focus: the Go button shows.
        onNodeWithTag(GO_TO).performClick()
        waitForIdle()
        assertEquals(Selection.Part(session.active), session.view.selection, "the part's parameters show")
        onNodeWithTag("$NUMBER_FIELD:hole").assertIsFocused()
    }

    @Test
    fun aFoldedPointIsThreeFieldsEditedInPlaceWithoutTheUnit() = uiTest {
        assertEquals("70", bare("70 mm"))
        assertEquals("thickness", bare("thickness"))
        session.view.select(Selection.Feature(dittocad.model.document.FeatureId("F3")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$XYZ_FIELD:$LOCATION_ROW:x").performTextReplacement("72")
        onNodeWithTag("$XYZ_FIELD:$LOCATION_ROW:x").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val cut = session.part.feature(
            dittocad.model.document.FeatureId("F3"),
        ).definition as dittocad.model.document.ExtrudeFeature
        assertEquals("72 mm", cut.origin[0], "a bare number is a length in the unit")
    }

    @Test
    fun theNameUnderTheCaretIsTheOneItIsInOrTouches() {
        assertEquals("hole", nameAt("hole / 2 + 1 mm", 2))
        assertEquals("hole", nameAt("hole / 2 + 1 mm", 4))
        assertEquals(null, nameAt("hole / 2 + 1 mm", 7))
        assertEquals("thickness", nameAt("2 * thickness", 13))
    }
}
