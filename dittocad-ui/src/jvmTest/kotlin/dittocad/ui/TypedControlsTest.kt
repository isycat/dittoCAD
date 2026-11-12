package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Report 130: a code volume's controls each set as what they hold is set. */
@OptIn(ExperimentalTestApi::class)
class TypedControlsTest {
    private val source = """
        enum class Style { ROUND, SQUARE, CHAMFER }
        enum class Finish { MATT, SATIN, GLOSS, MIRROR, BRUSHED }
        val size by param(40.mm)
        val count = 3
        val rounded = true
        val style = Style.SQUARE
        val finish = Finish.MATT
        volume("b", box(size, size, size))
    """.trimIndent()

    private fun session(): Pair<Session, FeatureId> {
        val (part, id) = Part().adding("block", CodeFeature(source))
        return Session(part, "code") to id
    }

    private fun Session.source(id: FeatureId) = (part.feature(id).definition as CodeFeature).source

    @Test
    fun aTruthIsASwitchAnEnumAChoiceAndAWholeNumberTakesNoFraction() = runComposeUiTest {
        val (session, id) = session()
        session.view.select(Selection.Feature(id))
        setContent { App(Workspace(session)) }
        assertEquals(
            listOf("size", "count", "rounded", "style", "finish"),
            session.controls(id).map { it.id.value },
            "${session.evaluation.problems} ${session.evaluation.scripts[id]?.controls?.map { it.id.value to it.origin }}",
        )
        onNode(
            isToggleable() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("$CONTROL_ROW:rounded")),
        ).performClick()
        waitForIdle()
        assertTrue("val rounded = false" in session.source(id), session.source(id))
        onNodeWithText("Chamfer").performClick()
        waitForIdle()
        assertTrue("val style = Style.CHAMFER" in session.source(id), session.source(id))
        onNodeWithTag("$CONTROL_ROW:finish").performClick()
        onNodeWithText("Gloss").performClick()
        waitForIdle()
        assertTrue("val finish = Finish.GLOSS" in session.source(id), session.source(id))
        val count = onNodeWithTag("$NUMBER_FIELD:count")
        count.performTextReplacement("2.5")
        count.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertTrue("val count = 3" in session.source(id), "a fraction is not taken: ${session.source(id)}")
        count.performTextReplacement("5")
        count.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertTrue("val count = 5" in session.source(id), session.source(id))
    }

    @Test
    fun anEntryReadsAsAWord() {
        assertEquals("Chamfer", entryName("CHAMFER"))
        assertEquals("Half round", entryName("HALF_ROUND"))
    }
}
