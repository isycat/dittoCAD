package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Several faces, edges or vertices picked on one volume are titled as one is: how many, then "of" what they belong to,
 * a link that selects it, never "on 1 volume" and never with no owner at all.
 */
@OptIn(ExperimentalTestApi::class)
class ManyPicksTitleTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )

    private fun edge(side: String): EdgeKey {
        val faces = setOf(FaceName("F1.top"), FaceName(side))
        return EdgeKey(
            "F1",
            Blends.edgesBetween(session.evaluation.solids.getValue(BodyId("F1")), FaceName("F1.top"), FaceName(side)).single(),
            faces,
        )
    }

    @Test
    fun severalFacesOfOneVolumeLinkItInTheTitle() = uiTest {
        session.view.select(Selection.Faces(session.view.shown.faces.filter { it.body == "F1" }.take(3)))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithText("3 faces of ").assertExists()
        onNodeWithText("3 faces on 1 volume").assertDoesNotExist()
        onNodeWithTag(MADE_BY).assertTextEquals("block").performClick()
        waitForIdle()
        assertEquals(Selection.Feature(FeatureId("F1")), session.view.selection)
    }

    @Test
    fun severalEdgesOfOneVolumeLinkItInTheTitle() = uiTest {
        session.view.select(Selection.Edges(listOf(edge("F1.side0"), edge("F1.side1"), edge("F1.side2"))))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithText("3 edges of ").assertExists()
        onNodeWithTag(MADE_BY).assertTextEquals("block")
    }

    @Test
    fun oneEdgeLinksItsVolumeInTheTitleAsAFaceDoes() = uiTest {
        session.view.select(Selection.Edges(listOf(edge("F1.side0"))))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag(MADE_BY).assertTextEquals("block").performClick()
        waitForIdle()
        assertEquals(Selection.Feature(FeatureId("F1")), session.view.selection)
    }
}
