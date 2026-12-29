package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import kotlin.test.Test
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
        session.view.select(Selection.Feature(prism))
        setContent { DittoTheme { InspectorContent(session) } }
        listOf(true, false).forEach { held ->
            waitForIdle()
            val heading = onNodeWithTag("$INSPECTOR_SECTION:${Language.spoken.constraints()}", useUnmergedTree = true).getBoundsInRoot()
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
