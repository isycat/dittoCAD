package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.FeatureId
import kotlin.test.Test

/** Every icon's tooltip names it wherever the pointer is on what it stands for (owner report 216). */
@OptIn(ExperimentalTestApi::class)
class TooltipTest {
    @Test
    fun anOperationsPillIsNamedWithThePointerAtItsCornerFarFromItsIcon() = runComposeUiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        setContent { App(Workspace(session)) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        onNode(hasText("Cut")).assertDoesNotExist()
        onNode(hasContentDescription("Cut") and !hasTestTag(VOLUME_ROW)).performMouseInput { moveTo(Offset(CORNER, CORNER)) }
        mainClock.advanceTimeBy(WAIT)
        waitForIdle()
        onNode(hasText("Cut")).assertExists()
    }

    private companion object {
        const val CORNER = 3f
        const val WAIT = 1_000L
    }
}
