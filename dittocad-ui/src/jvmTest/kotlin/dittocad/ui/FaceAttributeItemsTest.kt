package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 664. A face's rotation and location, attributes of the volume that made the face, are items in its inspector:
 * each edited there, and deleted on its own, the face then standing as made.
 */
@OptIn(ExperimentalTestApi::class)
class FaceAttributeItemsTest {
    private val top = FaceReference("F1.top")
    private val turn = FaceRotation(top, RotationAxis.Edge(EdgeReference(top, FaceReference("F1.side0"))), "10 deg")
    private val lift = FaceLocation(top, listOf("0 mm", "0 mm", "5 mm"))
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .let { part -> part.updating(FeatureId("F1")) { it.copy(faceRotations = listOf(turn), faceLocations = listOf(lift)) } }
    private val session = Session(block, "block")

    @Test
    fun aFacesRotationAndLocationAreItemsEachDeletedOnItsOwn() = uiTest {
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        session.view.select(Selection.Feature(FeatureId("F1")))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onAllNodes(hasText("Rotation of", substring = true), useUnmergedTree = true).fetchSemanticsNodes().let {
            assertTrue(it.isNotEmpty(), "the rotation is an item")
        }
        onAllNodes(hasTestTag(ITEM_DELETE), useUnmergedTree = true)[0].performScrollTo().performClick()
        waitForIdle()
        assertEquals(emptyList(), session.part.feature(FeatureId("F1")).faceRotations, "the rotation deleted")
        assertEquals(listOf(lift), session.part.feature(FeatureId("F1")).faceLocations, "the location kept")
        onAllNodes(hasTestTag(ITEM_DELETE), useUnmergedTree = true)[0].performScrollTo().performClick()
        waitForIdle()
        assertEquals(emptyList(), session.part.feature(FeatureId("F1")).faceLocations, "the location deleted")
        assertTrue(session.evaluation.problems.isEmpty(), "the face stands as made: ${session.evaluation.problems}")
    }
}
