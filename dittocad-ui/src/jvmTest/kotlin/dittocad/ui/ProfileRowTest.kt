package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An extrusion of a sketch shows one Profile row, as an extrusion of a rectangle or a circle does, with the sketch's
 * name as a link that opens it where the rectangle and circle choice stands; no caption, no button (owner report 219).
 */
@OptIn(ExperimentalTestApi::class)
class ProfileRowTest {
    @Test
    fun theProfileRowNamesTheSketchAsALinkThatOpensIt() = runComposeUiTest {
        val (withSketch, sketch) = Part().adding("outline", SketchFeature(SketchDefinition()))
        val (part, extrusion) = withSketch.adding("swept", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm"))
        val session = Session(part, "profile")
        session.view.select(Selection.Feature(extrusion))
        setContent { App(Workspace(session)) }
        waitForIdle()
        onAllNodes(hasText("Profile")).assertCountEquals(1)
        onAllNodes(hasText("Edit the sketch")).assertCountEquals(0)
        onAllNodes(hasText("Sweeps the regions", substring = true)).assertCountEquals(0)
        onAllNodes(hasTestTag(SKETCH_LINK)).assertCountEquals(1)
        onNodeWithTag(SKETCH_LINK).assertTextEquals("outline").performClick()
        waitForIdle()
        assertEquals(sketch, session.view.sketch.feature, "the link opens the sketch")
    }
}
