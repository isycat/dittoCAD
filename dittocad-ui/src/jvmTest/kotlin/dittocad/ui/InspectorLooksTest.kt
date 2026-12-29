package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Field
import dittocad.code.units.Dimension
import dittocad.model.document.Document
import dittocad.model.document.Part
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The inspector looks one way throughout (owner, 2026-12-09): a heading's button stands on its words' line and its rule
 * runs the panel's width; a name longer than its box reads from its start; an angle reads with the degree sign, and a
 * value shown so is not taken anew for being left untouched.
 */
@OptIn(ExperimentalTestApi::class)
class InspectorLooksTest {
    @Test
    fun aParametersBoxClickedStaysWhereItStood() = uiTest {
        val session = Session(Document.of(Part()), "p")
        session.change(session.part.withParameter("height", "25 mm"))
        setContent {
            DittoTheme { PanelsAlone { ParametersSection(session) } }
        }
        waitForIdle()
        val box = { onAllNodesWithTag("$NUMBER_FIELD:height", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot }
        val before = checkNotNull(box()) { "the parameter's box shown" }
        val field = onNodeWithTag("$NUMBER_FIELD:height", useUnmergedTree = true)
        // In its middle, where a person clicks: on its value, never on the buttons that show at its end.
        field.performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals(before, box(), "the parameter's box under the pointer stands where it stood, as big")
        field.performMouseInput {
            press()
            release()
        }
        waitForIdle()
        assertEquals(listOf("height"), session.part.parameters.map { it.name }, "a click on its value removes nothing")
        assertEquals(before, box(), "the parameter's box clicked stands where it stood, as big")
    }

    @Test
    fun aNameLongerThanItsBoxReadsFromItsStart() = uiTest {
        var name by mutableStateOf("Plaque")
        setContent {
            DittoTheme {
                Column {
                    Box(Modifier.width(NARROW)) { Field(name, {}, "Name", Modifier.fillMaxWidth().testTag(NAME)) }
                    Field("", {}, "Elsewhere", Modifier.testTag(NAME_ELSEWHERE))
                }
            }
        }
        waitForIdle()
        // Another element picked: its name comes from elsewhere, longer than the box.
        name = "17 - Plaque de base - 24400017"
        waitForIdle()
        assertEquals(TextRange.Zero, selection(), "a name set from elsewhere is shown from its start")
        onNodeWithTag(NAME).performClick()
        waitForIdle()
        onNodeWithTag(NAME_ELSEWHERE).performClick()
        waitForIdle()
        assertEquals(TextRange.Zero, selection(), "a name left is shown from its start")
    }

    @Test
    fun anAngleReadsWithTheDegreeSignAndIsNotTakenAnewUntouched() = uiTest {
        val taken = mutableListOf<String>()
        setContent {
            DittoTheme {
                Column(Modifier.width(PANEL)) {
                    NumberField("Rotation", "80.123456 deg", expressionCheck(emptyMap(), Dimension.ANGLE), { taken += it })
                    Field("", {}, "Elsewhere", Modifier.testTag(NAME_ELSEWHERE))
                }
            }
        }
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:Rotation").assert(reads("80.1235°"))
        val box = numberField("Rotation")
        val shown = { box.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text }
        assertEquals("80.123456°", shown(), "whole as it is typed in")
        onNodeWithTag(NAME_ELSEWHERE).performClick()
        waitForIdle()
        assertEquals(emptyList(), taken, "an angle left untouched is not taken")
    }

    @Test
    fun aValueWithWhatItComesToShowsWhole() = uiTest {
        var needed = 0
        setContent {
            DittoTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalParameterNames provides setOf("hole")) {
                    Column(Modifier.width(PANEL)) {
                        NumberField("Radius", "hole", { FieldCheck.Valid("8 mm", it) }, {})
                    }
                }
                val measurer = rememberTextMeasurer()
                val style = Ditto.type.body
                val caption = MaterialTheme.typography.bodySmall
                needed = measurer.measure(valueText("hole"), style).size.width +
                    measurer.measure(valueText("= 8 mm"), caption).size.width
            }
        }
        waitForIdle()
        val box = onNodeWithTag("$NUMBER_FIELD:Radius").fetchSemanticsNode().size.width
        // The name is drawn in the box's first half, before what it comes to.
        val shot = onNodeWithTag("$NUMBER_FIELD:Radius").captureToImage().toPixelMap()
        val fill = shot[shot.width / 2, 2]
        val inked = (0 until shot.width * 2 / 5).sumOf { x ->
            (0 until shot.height).count { y -> shot[x, y].let { abs(it.red - fill.red) + abs(it.blue - fill.blue) > INK } }
        }
        assertTrue(inked > NAME_INK, "the name shows in its box: $inked pixels inked")
        assertTrue(box >= needed, "the box, $box px, holds its value and what it comes to, $needed px")
    }

    private fun androidx.compose.ui.test.ComposeUiTest.selection(): TextRange? =
        onNode(textOf(hasTestTag(NAME))).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange)

    private companion object {
        const val INK = 0.3f

        // Far fewer pixels than a word's letters ink, more than an underline's end.
        const val NAME_INK = 20
        val PANEL = 320.dp
        val NARROW = 120.dp
        const val NAME = "name"
        const val NAME_ELSEWHERE = "elsewhere"
    }
}
