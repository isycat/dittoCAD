package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureLink
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 451, by the app's own commands: a cut through two elements offers Clone for each interaction, which makes
 * one linked cut in each in one undo step, and Unlink on the copy makes it a cut of its own.
 */
class CloneForEachUiTest {
    private fun block(x: String) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf(x, "0 mm", "0 mm"))

    private fun session(): Pair<Session, Workspace> {
        val (one, left) = Part().addingElement("left")
        val (two, right) = one.addingElement("right")
        val slot =
            ExtrudeFeature(
                ProfileDefinition.Rectangle("50 mm", "4 mm"),
                "30 mm",
                origin = listOf("-5 mm", "8 mm", "-10 mm"),
                operation = Operation.Cut(),
            )
        val part = two.adding("plate", block("0 mm"), element = left).first.adding("block", block("25 mm"), element = right).first
            .adding("slot", slot).first
        val session = Session(part, "clone")
        return session to Workspace(session)
    }

    @Test
    fun aCutThroughTwoElementsIsClonedIntoEachAndACloneUnlinks() {
        val (session, workspace) = session()
        val slot = session.part.features.last()
        session.view.select(Selection.Feature(session.part.features.first().id))
        assertFalse(workspace.available(Commands.CLONE_FOR_EACH), "not for a volume acting on nothing")
        session.view.select(Selection.Feature(slot.id))
        assertTrue(Commands.CLONE_FOR_EACH in workspace.selectionActions().map { it.id }, "offered for the cut")
        val steps = session.undoSteps.size
        assertTrue(workspace.runCommand(Commands.CLONE_FOR_EACH))
        assertEquals(steps + 1, session.undoSteps.size, "one undo step")
        val cuts = session.part.features.filter { (it.definition as? ExtrudeFeature)?.operation is Operation.Cut }
        assertEquals(session.part.elements.map { it.id }, cuts.map { it.element }, "one in each element")
        assertEquals(listOf(null, FeatureLink(slot.id)), cuts.map { it.link })
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(Selection.Rows(cuts.map { Selection.Feature(it.id) }), session.view.selection, "all of them selected")

        session.view.select(Selection.Feature(cuts.last().id))
        // Make independent is on the right click menu
        assertTrue(menuGroups(workspace).flatten().any { it.id == Commands.MAKE_INDEPENDENT }, "on the right button's menu")
        assertTrue(workspace.runCommand(Commands.MAKE_INDEPENDENT))
        assertNull(session.part.feature(cuts.last().id).link, "a cut of its own")
    }
}
