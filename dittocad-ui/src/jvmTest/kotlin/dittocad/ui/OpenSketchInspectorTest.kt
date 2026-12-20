package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import kotlin.test.Test
import kotlin.test.assertTrue

/** An open sketch, nothing in it picked, shows its own name and Suppress, as the deploy's UI check asks. */
@OptIn(ExperimentalTestApi::class)
class OpenSketchInspectorTest {
    @Test
    fun aNewSketchShowsItsNameAndSuppress() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        // A face left picked on the model as the sketch opens, as the deploy's UI check leaves one.
        session.view.select(Selection.Faces(listOf(session.view.shown.faces.first())))
        session.newSketch()
        setContent { DittoTheme { InspectorContent(session) } }
        waitForIdle()
        assertTrue(onAllNodes(hasText("Name")).fetchSemanticsNodes().isNotEmpty(), "Name shown, selection ${session.view.selection}")
        // Suppress is an icon named in its tooltip (regression case 696).
        assertTrue(onAllNodes(hasContentDescription(SUPPRESS)).fetchSemanticsNodes().isNotEmpty(), "Suppress shown")
    }
}
