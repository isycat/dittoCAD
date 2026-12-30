package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Questions over the model stand in the order they were asked, as the shared questions show them (docs/ux-standards.md
 * §4): the first asked first, whatever it asks; while an interaction holds the place none shows, and each keeps its place
 * in line; Enter and Escape reaching the window answer the one that shows.
 */
@OptIn(ExperimentalTestApi::class)
class QuestionOrderTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)
    private val block = FeatureId("F1")

    /** A fillet on the block, so a delete of the block asks whether it goes too. */
    private fun filleted() {
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val edge = Blends.edgesBetween(body, FaceName("F1.top"), FaceName("F1.side0")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, setOf(FaceName("F1.top"), FaceName("F1.side0"))))))
        assertTrue(workspace.runCommand(Commands.FILLET))
        workspace.answerQuestion("Enter")
        session.view.select(Selection.Empty)
    }

    @Test
    fun theFirstAskedStandsFirstAndKeepsItsPlaceThroughAHold() = uiTest {
        filleted()
        setContent { DittoScreen(workspace) }
        fun shows(tag: String?, why: String) {
            waitForIdle()
            assertEquals(listOfNotNull(tag), ASKED.filter { onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }, why)
        }
        session.view.unlockOffer = Unlocking.OfParameter("thickness")
        shows(UNLOCK_QUESTION, "the only one asked shows")
        session.view.select(Selection.Feature(block))
        assertTrue(workspace.runCommand(Commands.DELETE))
        shows(UNLOCK_QUESTION, "the delete asked second waits behind the unlock")
        session.view.pickingFace = block
        shows(null, "none shows while a face is being picked")
        assertFalse(workspace.answerQuestion("Enter"), "and no key answers one")
        session.view.pickingFace = null
        shows(UNLOCK_QUESTION, "and each is where it was in line")
        assertTrue(workspace.answerQuestion("Escape"), "Escape answers the one that shows")
        shows(DELETE_QUESTION, "the unlock dismissed, the delete stands")
        assertTrue(workspace.answerQuestion("Escape"))
        shows(null, "both are answered")
        assertTrue(session.part.features.any { it.id == block }, "nothing deleted")
    }

    private companion object {
        val ASKED = listOf(UNLOCK_QUESTION, DELETE_QUESTION)
    }
}
