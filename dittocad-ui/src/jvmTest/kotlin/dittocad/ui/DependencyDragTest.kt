package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 315, every edit respects the dependency graph, for dragging rows in the elements panel: a row can
 * go anywhere the order then keeps it, and nowhere what it builds on, or what builds on it, would keep it from standing.
 * There the place's line is drawn in the colour of a problem with why under it, and letting go changes nothing.
 */
@OptIn(ExperimentalTestApi::class)
class DependencyDragTest {
    private fun session(): Session {
        val two = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("post", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm", origin = listOf("80 mm", "0 mm", "0 mm"))).first
        val session = Session(two, "blocks")
        val body = session.evaluation.solids.getValue(BodyId("F1"))
        val faces = setOf(FaceName("F1.side0"), FaceName("F1.side1"))
        val edge = Blends.edgesBetween(body, FaceName("F1.side0"), FaceName("F1.side1")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
        Workspace(session).runCommand(Commands.FILLET)
        return session
    }

    private fun Session.row(name: String) = Selection.Feature(part.features.single { it.name == name }.id)

    private fun Session.names() = listed(null).map { item -> part.features.single { it.id == (item as Selection.Feature).id }.name }

    @Test
    fun aRowCannotGoAboveWhatItBuildsOnNorBelowWhatBuildsOnItAndSaysWhy() {
        val session = session()
        assertEquals(listOf("block", "Fillet", "post"), session.names(), "right after what it builds on")
        val above = session.place(session.row("Fillet"), Drop.Beside(session.row("block"), after = false))
        assertEquals(RowPlace.Held("\"Fillet\" comes after \"block\", which it builds on"), above)
        assertNull(session.placing(session.row("Fillet"), Drop.Beside(session.row("block"), after = false)))
        val below = session.place(session.row("block"), Drop.Beside(session.row("Fillet"), after = true))
        assertEquals(RowPlace.Held("\"Fillet\" builds on \"block\", so it comes after it"), below)
        // Past a volume it does not build on, it goes where it is let go, and stays there.
        val past = assertIs<RowPlace.To>(session.place(session.row("Fillet"), Drop.Beside(session.row("post"), after = true)))
        session.change(past.part)
        assertEquals(listOf("block", "post", "Fillet"), session.names())
        assertEquals(emptyList<Any>(), session.evaluation.problems)
    }

    @Test
    fun aRowItDoesNotBuildOnGoesAboveItWhereLetGo() {
        val session = session()
        val placed = assertIs<RowPlace.To>(session.place(session.row("post"), Drop.Beside(session.row("Fillet"), after = false)))
        session.change(placed.part)
        assertEquals(listOf("block", "post", "Fillet"), session.names())
        assertEquals(emptyList<Any>(), session.evaluation.problems)
    }

    @Test
    fun aSelectedRowMarksWhatItBuildsOnAndWhatBuildsOnIt() {
        val session = session()
        session.view.select(session.row("Fillet"))
        assertEquals(mapOf<Selection, RowRelation>(session.row("block") to RowRelation.BUILT_ON), session.relations(null))
        session.view.select(session.row("block"))
        assertEquals(mapOf<Selection, RowRelation>(session.row("Fillet") to RowRelation.BUILDS_ON), session.relations(null))
        session.view.select(session.row("post"))
        assertEquals(emptyMap<Selection, RowRelation>(), session.relations(null), "the post stands apart from both")
    }

    @Test
    fun aSizeDraggedReadsWhatTheSelectedRowBuildsOnOnceAndAnotherOrderReadsItAgain() {
        val session = session()
        session.view.select(session.row("Fillet"))
        val marked = mapOf<Selection, RowRelation>(session.row("block") to RowRelation.BUILT_ON)
        assertEquals(marked, session.relations(null))
        val worked = session.related.worked
        val block = session.row("block").id
        repeat(STEPS) { step ->
            session.update(block) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${21 + step} mm")) }
            assertEquals(marked, session.relations(null))
        }
        assertEquals(worked, session.related.worked, "the order stands while a size is dragged: nothing is read from it again")
        // What decides the order changed, the order is another and is read again.
        val (more, _) = session.part.adding("lid", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "2 mm"))
        session.change(more)
        assertEquals(marked, session.relations(null))
        assertEquals(worked + 1, session.related.worked)
    }

    @Test
    fun aRowCannotGoToALevelWhereItCouldNotReachWhatItBuildsOn() {
        val session = session()
        val (grouped, group) = session.part.addingElement("group")
        session.change(grouped)
        val fillet = session.row("Fillet")
        val why = "\"Fillet\" builds on \"block\", which it could not reach from there"
        assertEquals(why, session.unreachedIn(checkNotNull(session.part.movingInto(fillet, group))), "alone into an element")
        // With its block in the element first, it follows; and then the block cannot leave it behind.
        session.change(checkNotNull(session.part.movingInto(session.row("block"), group)))
        val following = checkNotNull(session.part.movingInto(fillet, group))
        assertNull(session.unreachedIn(following))
        session.change(following)
        assertEquals(emptyList<Any>(), session.evaluation.problems)
        val block = session.row("block")
        assertEquals(why, session.unreachedIn(checkNotNull(session.part.movingInto(block, null))), "its block back out")
        assertEquals(RowPlace.Held(why), session.place(block, Drop.Beside(session.row("post"), after = true)), "or out beside a row")
        assertNull(session.unreachedIn(checkNotNull(session.part.movingInto(fillet, null))))
    }

    @Test
    fun groupingARowBringsWhatItBuildsOnAndUngroupingNeverLeavesItBehind() {
        val session = session()
        val workspace = Workspace(session)
        val why = "\"Fillet\" builds on \"block\", which it could not reach from there"
        val made = session.undoSteps.size
        session.view.select(session.row("Fillet"))
        assertTrue(workspace.runCommand(Commands.GROUP))
        assertEquals(made + 1, session.undoSteps.size, "one change to undo")
        val group = session.part.elements.single().id
        assertEquals(listOf(group, null, group), session.part.features.map { it.element }, "the block went in with its fillet")
        assertEquals(emptyList<Any>(), session.evaluation.problems)
        // The block alone does not come out from under its fillet.
        val steps = session.undoSteps.size
        session.view.select(session.row("block"))
        assertTrue(workspace.runCommand(Commands.UNGROUP))
        assertEquals(why, "${session.view.refused?.said}")
        assertEquals(steps, session.undoSteps.size, "nothing changed")
        // Its block inside another element cannot follow it into a new one.
        session.view.select(Selection.Element(group))
        assertTrue(workspace.runCommand(Commands.UNGROUP))
        session.view.select(session.row("block"))
        assertTrue(workspace.runCommand(Commands.GROUP))
        val elements = session.part.elements.size
        session.view.select(session.row("Fillet"))
        assertTrue(workspace.runCommand(Commands.GROUP))
        assertEquals(why, "${session.view.refused?.said}")
        assertEquals(elements, session.part.elements.size, "no element made")
    }

    @Test
    fun theKeysMoveARowAPlaceUpOrDownAndSayWhyWhereItCannotGo() {
        val session = session()
        val workspace = Workspace(session)
        session.view.select(session.row("block"))
        assertTrue(!workspace.available(RowCommands.MOVE_UP), "the first row has nowhere up to go")
        session.view.select(session.row("post"))
        assertTrue(!workspace.available(RowCommands.MOVE_DOWN), "nor the last down")
        session.view.select(session.row("Fillet"))
        assertTrue(workspace.runKeys("Alt+Down"))
        assertEquals(listOf("block", "post", "Fillet"), session.names())
        assertEquals(session.row("Fillet"), session.view.selection, "still picked, to go on")
        assertEquals("Reorder Fillet", session.undoSteps.first(), "the post keeps its priority")
        assertTrue(workspace.runKeys("Alt+Up"))
        assertEquals(listOf("block", "Fillet", "post"), session.names())
        val steps = session.undoSteps.size
        assertTrue(workspace.runKeys("Alt+Up"))
        assertEquals("\"Fillet\" comes after \"block\", which it builds on", "${session.view.refused?.said}")
        assertEquals(listOf("block", "Fillet", "post"), session.names())
        assertEquals(steps, session.undoSteps.size, "nothing to undo")
        assertTrue(RowCommands.MOVE_UP !in menuGroups(workspace).flatten().map { it.id }, "keys only, not in the row's menu")
    }

    @Test
    fun theHeldPlaceShowsWhyWhileCarriedAndLettingGoThereChangesNothing() = uiTest {
        val session = session()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val steps = session.undoSteps.size
        val priorities = session.part.features.map { it.priority }
        carry("Fillet", "block") {
            onNodeWithTag(ROW_HELD).assertTextEquals("\"Fillet\" comes after \"block\", which it builds on")
        }
        assertEquals(listOf("block", "Fillet", "post"), session.names(), "it stays after what it builds on")
        assertEquals(priorities, session.part.features.map { it.priority }, "no priority changed")
        assertEquals(steps, session.undoSteps.size, "nothing to undo")
        onNode(hasTestTag(ROW_HELD)).assertDoesNotExist()
    }

    @Test
    fun anElementsRowDoesNotTakeInWhatCouldNotReachWhatItBuildsOnAndSaysWhy() = uiTest {
        val session = session()
        session.change(session.part.addingElement("group").first)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val steps = session.undoSteps.size
        carry("Fillet", "group", ELEMENT_ROW, MIDDLE) {
            onNodeWithTag(ROW_HELD).assertTextEquals("\"Fillet\" builds on \"block\", which it could not reach from there")
        }
        assertNull(session.part.features.single { it.name == "Fillet" }.element, "it stays at the part's level")
        assertEquals(steps, session.undoSteps.size, "nothing to undo")
        assertEquals(emptyList<Any>(), session.evaluation.problems)
    }

    /** Carries [from]'s row to [onto]'s, [share] of the way down it, checks [whileCarried], and lets go. */
    private fun ComposeUiTest.carry(
        from: String,
        onto: String,
        tag: String = VOLUME_ROW,
        share: Float = EDGE,
        whileCarried: ComposeUiTest.() -> Unit,
    ) {
        val source = onNode(hasTestTag(VOLUME_ROW) and hasText(from, substring = true))
        val start = source.fetchSemanticsNode().boundsInRoot.center
        val target = onNode(hasTestTag(tag) and hasText(onto, substring = true)).fetchSemanticsNode().boundsInRoot
        val end = Offset(target.center.x, target.top + target.height * share)
        source.performMouseInput {
            moveTo(center)
            press()
            repeat(STEPS) { moveBy((end - start) / STEPS.toFloat()) }
        }
        waitForIdle()
        whileCarried()
        source.performMouseInput { release() }
        waitForIdle()
    }

    private companion object {
        const val STEPS = 6
        const val EDGE = 0.15f
        const val MIDDLE = 0.5f
    }
}
