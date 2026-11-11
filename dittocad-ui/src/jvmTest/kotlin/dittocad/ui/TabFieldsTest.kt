package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tab moves the keyboard to the inspector's next field and Shift+Tab back, taking what was typed as leaving a field
 * does (report 344, the standard-UX audit).
 */
@OptIn(ExperimentalTestApi::class)
class TabFieldsTest {
    @Test
    fun tabAndShiftTabMoveBetweenTheInspectorsFields() = runComposeUiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        sample.view.select(Selection.Part(sample.active))
        setContent { App(Workspace(sample)) }
        val numbers = SemanticsMatcher("a number field") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$NUMBER_FIELD:") == true
        }
        val tags = onAllNodes(numbers).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        assertTrue(tags.size >= 2, "two fields at least: $tags")
        val (first, second) = tags
        onNodeWithTag(first).performClick()
        onNodeWithTag(first).performTextReplacement("25 mm")
        onNodeWithTag(first).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        onNodeWithTag(second).assertIsFocused()
        assertEquals("25 mm", sample.part.parameters.single { "$NUMBER_FIELD:${it.name}" == first }.expression, "Tab takes it")
        onNodeWithTag(second).performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        waitForIdle()
        onNodeWithTag(first).assertIsFocused()
    }
}
