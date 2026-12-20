package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression case 621: a value an instance takes from its source is shown by a mark beside the control, a link to the
 * source with a tooltip, never a sentence under it.
 */
@OptIn(ExperimentalTestApi::class)
class InheritedMarkTest {
    @Test
    fun anInstancesIgnoreOverlapsShowsTheMarkAndNoSentenceAndTheMarkPicksTheSource() = uiTest {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val source = session.document.parts.single().id
        session.view.enterPart(null)
        session.instancePart(source)
        val instance = session.document.parts.single { it.id != source }.id
        session.view.select(Selection.Part(instance))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        // Beside its name, the link to its source; beside Skip overlap check, the mark of where that is set.
        assertEquals(2, onAllNodesWithTag(INHERITED_MARK).fetchSemanticsNodes().size, "a mark beside Skip overlap check too")
        assertEquals(0, onAllNodesWithText("which it is an instance of", substring = true).fetchSemanticsNodes().size, "no sentence")
        onAllNodesWithTag(INHERITED_MARK)[1].performClick()
        waitForIdle()
        assertEquals(Selection.Part(source), session.view.selection, "a click picks the source")
    }
}
