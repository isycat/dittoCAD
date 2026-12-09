package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * docs/ux-standards.md §10: nothing moves or resizes on hover. A parameter's Remove button shows only under the pointer,
 * and its room is kept while it is hidden, so the value box keeps its size and place as the pointer comes and goes.
 */
@OptIn(ExperimentalTestApi::class)
class ParameterHoverTest {
    @Test
    fun aParametersValueBoxKeepsItsSizeAsThePointerComesOverIt() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE).also { it.view.select(Selection.Part(it.active)) }
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val field = onNodeWithTag("$NUMBER_FIELD:thickness")
        val away = field.getBoundsInRoot()
        onNodeWithTag("$PARAMETER_ROW:thickness").performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithContentDescription("Remove thickness").assertExists()
        assertEquals(away, field.getBoundsInRoot(), "the value box as it was before the pointer came")
    }
}
