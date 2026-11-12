package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals

/** Ctrl+A picks everything in the edit context open (report 341, the standard-UX audit). */
@OptIn(ExperimentalTestApi::class)
class SelectAllTest {
    @Test
    fun ctrlAOnThePartPicksEveryRowAtTheLevelEdited() = runComposeUiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        setContent { App(workspace) }
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
        waitForIdle()
        assertEquals(Selection.Rows(bracket.listed(null)), bracket.view.selection)
    }

    @Test
    fun inASketchItPicksEveryPointAndCurve() {
        var drawn = SketchDefinition()
        val (a, b) = listOf(0.0 to 0.0, 10.0 to 0.0).map { (x, y) -> drawn.addingPoint(x, y).also { drawn = it.first }.second }
        drawn = drawn.addingCurve { SketchCurve.Line(it, a, b) }.first
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.add("sketch", SketchFeature(drawn))
        session.openSketch(session.part.features.last().id)
        val workspace = Workspace(session)
        assertEquals(true, workspace.runCommand(Commands.SELECT_ALL))
        assertEquals(
            drawn.points.map { SketchItem.Point(it.id) } + drawn.curves.map { SketchItem.Curve(it.id) },
            session.view.sketch.picked,
        )
    }
}
