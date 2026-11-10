package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Hiding and showing, one way for every kind of row and selection: the hide key leaves a selection alike (report 264),
 * every row that can hold something to hide has its button from the start (261), and an element dissolves (248).
 */
@OptIn(ExperimentalTestApi::class)
class VisibilityTest {
    private val plate = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")
    private val post = FeatureDefinition.Extrude(
        ProfileDefinition.Rectangle("5 mm", "5 mm"),
        "30 mm",
        origin = listOf("60 mm", "0 mm", "0 mm"),
    )

    private fun twoVolumes() = Session(Part().adding("plate", plate).first.adding("post", post).first, "plate")

    @Test
    fun theHideKeyHidesASelectionPartlyShownAllAndShowsOneWhollyHidden() {
        val session = twoVolumes()
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertTrue(workspace.runCommand(Commands.HIDE))
        assertEquals(setOf(BodyId("F1")), session.view.hidden, "the plate hidden")
        assertEquals(Selection.Feature(FeatureId("F1")), session.view.selection, "and still selected")
        assertTrue(workspace.available(Commands.HIDE), "a volume wholly hidden can still be shown with the key")
        assertTrue(workspace.runCommand(Commands.HIDE))
        assertEquals(emptySet(), session.view.hidden, "shown again")

        session.view.setHidden(Showing(setOf(BodyId("F1"))), true)
        session.view.select(Selection.Part(session.active))
        assertTrue(workspace.runCommand(Commands.HIDE))
        assertEquals(setOf(BodyId("F1"), BodyId("F2")), session.view.hidden, "partly shown: all hidden")
        assertTrue(workspace.runCommand(Commands.HIDE), "pressed again, on the part still selected")
        assertEquals(emptySet(), session.view.hidden, "wholly hidden: all shown")
    }

    @Test
    fun everyRowThatCanHoldSomethingHasItsButtonFromTheStart() = runComposeUiTest {
        val slot = FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("10 mm", "40 mm"),
            "5 mm",
            origin = listOf("15 mm", "-10 mm", "-1 mm"),
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(Direction.ALONG),
        )
        val part = Part().adding("plate", plate).first.adding("slot", slot).first.addingElement("element 1").first
        val session = Session(part, "plate")
        setContent { App(Workspace(session)) }
        val buttons = onAllNodesWithContentDescription("Hide")
        // The part, the plate, the slot that cut it, and the element with nothing in it yet.
        assertEquals(4, buttons.fetchSemanticsNodes().size, "a hide button on every row")
        buttons[2].assertIsEnabled()
        buttons[3].assertIsNotEnabled()
        session.view.toggleHidden(session.view.shownBy(Selection.Feature(FeatureId("F2"))))
        assertEquals(setOf(BodyId("F1")), session.view.hidden, "the cut's row hides the volume it cut")
    }

    @Test
    fun dissolvingAnElementPutsWhatItHeldInItsPlaceAndUndoTakesItBack() {
        val (withElement, element) = Part().addingElement("element 1")
        val session = Session(withElement.adding("plate", plate, element = element).first, "plate")
        session.view.select(Selection.Element(element))
        val workspace = Workspace(session)
        assertTrue(workspace.available(Commands.DISSOLVE))
        val before = session.evaluation.bodies.mapValues { it.value.bounds }
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        assertTrue(session.part.elements.isEmpty(), "the element gone")
        assertNull(session.part.feature(FeatureId("F1")).element, "its volume the part's")
        assertEquals(before, session.evaluation.bodies.mapValues { it.value.bounds }, "where it stood")
        session.undo()
        assertEquals(listOf(ElementId("E1")), session.part.elements.map { it.id }, "undone in one step")
        assertEquals(ElementId("E1"), session.part.feature(FeatureId("F1")).element)
        session.view.select(Selection.Feature(FeatureId("F1")))
        assertFalse(workspace.available(Commands.DISSOLVE), "only an element dissolves")
    }
}
