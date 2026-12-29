package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.linksOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * CON-04 (Model: links): the inspector's one list of links serves a sketch on a face and a volume snapped to a corner
 * alike, a row each part, each broken from its row alone.
 */
@OptIn(ExperimentalTestApi::class)
class LinkListTest {
    private val withPlate = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
    private val plate = withPlate.second
    private val withSketch = withPlate.first.adding("drawn", SketchFeature(SketchDefinition(face = FaceReference("${plate.value}.top"))))
    private val withPost = withSketch.first.adding("post", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "10 mm"))
    private val session = Session(withPost.first, "plate")
    private val sketch = withSketch.second
    private val post = withPost.second

    @Test
    fun aSketchOnAFaceIsListedAndUnlinkedFromItsRow() = uiTest {
        assertTrue(session.part.linksOf(sketch).isNotEmpty(), "the sketch follows the face")
        setContent { DittoTheme { PanelsAlone { LinksSection(session, sketch) } } }
        assertEquals(1, onAllNodesWithTag(LINK_ROW).fetchSemanticsNodes().size, "its face listed")
        onAllNodesWithContentDescription(UNLINK_TITLE)[0].performClick()
        waitForIdle()
        assertTrue(session.part.linksOf(sketch).isEmpty(), "it no longer follows the face")
    }

    @Test
    fun aSnappedVolumeIsListedTheSameWayAndUnlinkedFromItsRow() = uiTest {
        val corner = assertNotNull(cornerAt(session.active, BodyId(plate.value), Vec3(40.0, 30.0, 20.0), session.evaluation.solids))
        session.changeDocument(
            session.document.copy(
                snapLinks = listOf(SnapLink(SnappedHandle(session.active, HandleOwner.Feature(post), HandleNames.LOCATION), corner)),
            ),
        )
        setContent { DittoTheme { PanelsAlone { LinksSection(session, post) } } }
        assertEquals(1, onAllNodesWithTag(SNAP_LINK_ROW).fetchSemanticsNodes().size, "its corner listed")
        onNodeWithText("Located at").assertExists()
        onAllNodesWithContentDescription(UNLINK_TITLE)[0].performClick()
        waitForIdle()
        assertEquals(emptyList(), session.document.snapLinks, "unlinked, left where it stands")
    }
}
