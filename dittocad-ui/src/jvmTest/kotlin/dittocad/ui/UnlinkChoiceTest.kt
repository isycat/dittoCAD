package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * An element with several links is valid, and Unlink, by its button or Ctrl+Alt+G, lists them to pick which to cut;
 * with one it cuts it at once (owner, 2026-11-16).
 */
@OptIn(ExperimentalTestApi::class)
class UnlinkChoiceTest {
    /** An element holding a block extruded up to a plane and the block mirrored in it: two links, both to the plane. */
    private fun twoLinks(): Pair<Workspace, Session> {
        val (planed, plane) = Part().adding("top", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm"))))
        val (held, element) = planed.addingElement("lugs")
        val (blocked, block) = held.adding(
            "block",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", extent = Extent.UpTo(plane)),
            element = element,
        )
        val part = blocked.adding("image", MirrorFeature(block, PlaneReference.Construction(plane)), element = element).first
        val session = Session(part, "links")
        session.view.select(Selection.Element(element))
        return Workspace(session) to session
    }

    @Test
    fun severalLinksOpenTheListAndOneIsCutAlone() = uiTest {
        val (workspace, session) = twoLinks()
        val element = session.part.elements.single().id
        val choices = session.linkChoices(element)
        assertEquals(listOf("block: follows plane top", "image: follows plane top", "image: reflects block"), choices.map { it.label })
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(workspace.runKeys("Ctrl+Alt+G"), "Unlink's key")
        waitForIdle()
        assertTrue(session.view.choosingLink, "the list is open, nothing cut yet")
        assertTrue(session.isLinked(session.part.features.single { it.name == "block" }.id))
        onNodeWithText(ALL_LINKS).assertExists()
        onNodeWithTag("$LINK_CHOICE:${choices.first().label}").performClick()
        waitForIdle()
        assertFalse(session.isLinked(session.part.features.single { it.name == "block" }.id), "the block's link cut")
        assertTrue(session.isLinked(session.part.features.single { it.name == "image" }.id), "the mirror's kept")
        assertFalse(session.view.choosingLink)
        session.undo()
        assertTrue(session.isLinked(session.part.features.single { it.name == "block" }.id), "one undo puts it back")
    }

    @Test
    fun theButtonOpensTheListAndAllLinksCutsEvery() = uiTest {
        val (workspace, session) = twoLinks()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag(UNLINK_BUTTON).performClick()
        waitForIdle()
        onNodeWithTag("$LINK_CHOICE:$ALL_LINKS").performClick()
        waitForIdle()
        assertTrue(session.part.features.none { session.isLinked(it.id) }, "every link cut")
    }

    @Test
    fun oneLinkIsCutAtOnce() {
        val (_, session) = twoLinks()
        val image = session.part.features.single { it.name == "image" }.id
        session.unlink(image)
        session.unlink(session.part.features.single { it.name == "block" }.id)
        val workspace = Workspace(session)
        session.view.select(Selection.Element(session.part.elements.single().id))
        assertEquals(listOf("image: reflects block"), session.linkChoices(session.part.elements.single().id).map { it.label })
        assertTrue(workspace.runKeys("Ctrl+Alt+G"))
        assertFalse(session.view.choosingLink, "no list for one link")
        assertTrue(session.part.feature(image).definition is ExtrudeFeature, "the mirror a reflected copy of its own")
    }
}
