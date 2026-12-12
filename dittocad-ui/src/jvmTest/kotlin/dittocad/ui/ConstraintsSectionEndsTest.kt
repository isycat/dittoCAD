package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An element's constraints stand after its fields, under one heading, so no field reads as one of them and the section
 * ends where the inspector's next heading or its end does (report 191).
 */
@OptIn(ExperimentalTestApi::class)
class ConstraintsSectionEndsTest {
    @Test
    fun aPrismsExtentStandsAboveItsConstraintsHeldOrRemoved() = uiTest {
        val session = Session(Part(), "parts")
        val workspace = Workspace(session)
        assertTrue(workspace.runCommand(Commands.ADD_PRISM))
        workspace.runKeys("Enter")
        val prism = session.part.features.last().id
        setContent {
            DittoTheme {
                Column(Modifier.width(320.dp)) {
                    val definition = watched(session, prism) { session.part.featureOrNull(prism)?.definition }
                    definition?.let { DeclaredValues(session, prism, it, null) }
                }
            }
        }
        listOf(true, false).forEach { held ->
            waitForIdle()
            val headings = onAllNodesWithTag(HEADING, useUnmergedTree = true)
            val words = headings.fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString() }
            assertEquals(1, words.count { it == Language.spoken.constraints() }, "one constraints heading among $words, held $held")
            assertEquals(Language.spoken.constraints(), words.last(), "the constraints are the last section, held $held")
            val heading = headings[words.lastIndex].getBoundsInRoot()
            val extent = onNodeWithText(Language.spoken.extent(), useUnmergedTree = true).getBoundsInRoot()
            assertTrue(extent.bottom <= heading.top, "the extent above the constraints, held $held")
            if (held) session.setDefinition(prism, regularity(session, prism).set(false))
        }
    }

    private fun regularity(session: Session, prism: FeatureId): ToolInput.OnOff {
        val values = session.part.feature(prism).definition.values(session, prism, null).orEmpty()
        return values.filterIsInstance<ToolInput.OnOff>().single { it.constraint }
    }
}
