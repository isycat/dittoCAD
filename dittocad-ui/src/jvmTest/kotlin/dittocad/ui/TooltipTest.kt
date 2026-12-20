package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.FeatureId
import kotlin.test.Test

/** Every icon's tooltip names it wherever the pointer is on what it stands for (regression case 216). */
@OptIn(ExperimentalTestApi::class)
class TooltipTest {
    @Test
    fun anOperationsPillIsNamedWithThePointerAtItsCornerFarFromItsIcon() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        onNode(hasText("Cut")).assertDoesNotExist()
        onNode(hasContentDescription("Cut") and !hasTestTag(VOLUME_ROW) and !isButton).performMouseInput { moveTo(Offset(CORNER, CORNER)) }
        mainClock.advanceTimeBy(WAIT)
        waitForIdle()
        onNode(hasText("Cut")).assertExists()
    }

    private companion object {
        const val CORNER = 3f
        const val WAIT = 1_000L
    }
}

// The operation's pill, not the Cut tool's button among the selection's tools, which shares its name.
private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
