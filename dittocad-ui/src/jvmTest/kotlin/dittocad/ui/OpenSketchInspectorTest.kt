package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import kotlin.test.Test
import kotlin.test.assertTrue

/** An open sketch, nothing in it picked, shows its own name and Suppress, as the deploy's UI check asks. */
@OptIn(ExperimentalTestApi::class)
class OpenSketchInspectorTest {
    @Test
    fun aNewSketchIsTitledByItsNameAndShowsSuppress() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        // A face left picked on the model as the sketch opens, as the deploy's UI check leaves one.
        session.view.select(Selection.Faces(listOf(session.view.shown.faces.first())))
        session.newSketch()
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        val sketch = session.part.features.last().name
        assertTrue(
            onAllNodes(inspectorTitled(sketch)).fetchSemanticsNodes().isNotEmpty(),
            "titled $sketch, selection ${session.view.selection}",
        )
        assertTrue(onAllNodes(namedAction(SUPPRESS)).fetchSemanticsNodes().isNotEmpty(), "Suppress shown")
    }
}
