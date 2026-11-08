package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.Parameter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The part's parameters, as the inspector shows them with nothing selected, driven as a user would. */
@OptIn(ExperimentalTestApi::class)
class ParametersTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aParameterIsAddedAsNameEqualsValueAndABareNumberIsAMillimetreLength() = runComposeUiTest {
        setContent { App(Workspace(session)) }
        onNodeWithContentDescription("Add parameter").performClick()
        onNodeWithTag(ADD_PARAMETER).performTextInput("width = 40")
        onNodeWithText("= 40 mm").assertExists()
        onNodeWithTag(ADD_PARAMETER).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(Parameter("width", "40 mm"), session.document.parameters.last())
        onNodeWithTag("$PARAMETER_ROW:width").assertExists()
    }

    @Test
    fun theUnitChipMakesABareNumberAnAngleOrAPlainNumber() = runComposeUiTest {
        setContent { App(Workspace(session)) }
        onNodeWithTag(UNIT_CHIP).performClick()
        onNodeWithTag(ADD_PARAMETER).performTextInput("tilt = 15")
        onNodeWithTag(ADD_PARAMETER).performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag(UNIT_CHIP).performClick()
        onNodeWithTag(ADD_PARAMETER).performTextInput("count = 4")
        onNodeWithTag(ADD_PARAMETER).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf(Parameter("tilt", "15 deg"), Parameter("count", "4")), session.document.parameters.takeLast(2))
    }

    @Test
    fun aNameAlreadyTakenOrAMalformedLineIsRefusedWhereItIsTyped() = runComposeUiTest {
        setContent { App(Workspace(session)) }
        val before = session.document.parameters
        onNodeWithTag(ADD_PARAMETER).performTextInput("thickness = 3")
        onNodeWithText("thickness is already a parameter").assertExists()
        onNodeWithTag(ADD_PARAMETER).performKeyInput { pressKey(Key.Enter) }
        onNodeWithTag(ADD_PARAMETER).performTextReplacement("40")
        onNodeWithText("write a name, then = and its value, as width = 40").assertExists()
        onNodeWithTag(ADD_PARAMETER).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(before, session.document.parameters, "nothing is added")
    }

    @Test
    fun aParameterIsEditedInItsRowKeepsItsDimensionAndIsRemovedFromTheButtonUnderThePointer() = runComposeUiTest {
        setContent { App(Workspace(session)) }
        onNodeWithTag("$NUMBER_FIELD:thickness").performTextReplacement("25")
        onNodeWithTag("$NUMBER_FIELD:thickness").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("25 mm", session.document.parameters.first { it.name == "thickness" }.expression)
        onNodeWithContentDescription("Remove hole").assertDoesNotExist()
        onNodeWithTag("$PARAMETER_ROW:hole").performMouseInput { moveTo(center) }
        onNodeWithContentDescription("Remove hole").performClick()
        waitForIdle()
        assertTrue(session.document.parameters.none { it.name == "hole" })
    }
}
