package dittocad.ui

import com.isycat.compose.ditto.BarFill
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals

/** What every selection can do has buttons on the action bar only where the person asked for them (docs/ux-standards.md §14). */
class ClickyBarTest {
    @Test
    fun aSlickBarHoldsToolsAloneAndAClickyOneWhatEverySelectionCanDoToo() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(FeatureId("F1")))
        fun every() = workspace.offers.now(workspace).map { it.first.id }.filter { it in Commands.FOR_ANY_SELECTION }
        assertEquals(emptyList(), every())
        workspace.interfaceSettings.chooseActionBar(BarFill.Clicky)
        assertEquals(Commands.FOR_ANY_SELECTION.toSet(), every().toSet())
    }
}
