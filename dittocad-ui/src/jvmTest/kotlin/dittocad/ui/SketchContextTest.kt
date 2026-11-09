package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sketch open is an edit context like an element's: the last step of the path at the top, left as any other is. */
@OptIn(ExperimentalTestApi::class)
class SketchContextTest {
    @Test
    fun anOpenSketchIsTheLastStepOfTheEditingPathAndItsPartsStepLeavesIt() = runComposeUiTest {
        val part = Session(Part(), "bracket")
        part.newSketch()
        val name = part.part.features.single().name
        setContent { App(Workspace(part)) }
        waitForIdle()
        onNode(hasText(name) and hasAnyAncestor(hasTestTag(EDITING_PATH))).assertExists("the sketch is in the path")
        onNode(hasText(part.part.name) and hasAnyAncestor(hasTestTag(EDITING_PATH))).performClick()
        waitForIdle()
        assertEquals(null, part.view.sketch.feature, "going to the part leaves the sketch")
    }

    @Test
    fun enteringAnyOtherContextClosesTheSketch() {
        val part = Session(Part(), "bracket")
        part.newSketch()
        part.view.enter(null)
        assertEquals(null, part.view.sketch.feature)
    }
}
