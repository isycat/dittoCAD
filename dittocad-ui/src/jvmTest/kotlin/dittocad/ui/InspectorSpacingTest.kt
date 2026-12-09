package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import dittocad.model.document.ExtrudeFeature
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The inspector's rows stand evenly down the panel, a row of choices taking the same room as a row with a field (report
 * 472).
 */
@OptIn(ExperimentalTestApi::class)
class InspectorSpacingTest {
    @Test
    fun rowsOfChoicesAndRowsOfFieldsStandEvenlyDownThePanel() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.view.select(Selection.Feature(session.part.features.first { it.definition is ExtrudeFeature }.id))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        // Choices, then fields, then a choice, then a field: every step between them alike.
        val middles = listOf("Type", "Profile", "Width", "Height", "Extent")
            .map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.center.y }
        val steps = middles.zipWithNext { above, below -> below - above }
        assertTrue(steps.all { abs(it - steps.first()) < 0.5f }, "one step between every row: $steps")
    }
}
