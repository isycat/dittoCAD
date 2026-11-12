package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import kotlin.test.Test

/**
 * Of an extrusion of a sketch, the sketch and an extrusion of a rectangle, only the first is linked, and only its row
 * shows the link mark (owner report 266).
 */
@OptIn(ExperimentalTestApi::class)
class LinkMarkTest {
    @Test
    fun aLinkedFeaturesRowShowsTheLinkMark() = runComposeUiTest {
        val (withSketch, sketch) = Part().adding("profile", SketchFeature(SketchDefinition()))
        val part = withSketch
            .adding("swept", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "10 mm")).first
            .adding("plain", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        setContent { App(Workspace(Session(part, "links"))) }
        waitForIdle()
        onAllNodes(hasTestTag(LINK_MARK), useUnmergedTree = true).assertCountEquals(1)
    }
}
