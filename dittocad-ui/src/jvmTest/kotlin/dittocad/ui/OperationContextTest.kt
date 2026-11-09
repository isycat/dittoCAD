package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The bracket's cuts opened in their own edit context: the bore inside the boss, and the slots in the part. */
@OptIn(ExperimentalTestApi::class)
class OperationContextTest {
    private val boss = ElementId("E1")
    private val bore = FeatureId("F3")
    private val slots = FeatureId("F4")
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE)
    private val workspace = Workspace(bracket)

    @Test
    fun cutsJoinsAndIntersectionsHaveAContextAndOtherVolumesDoNot() {
        assertTrue(bracket.part.isOperation(bore))
        assertTrue(bracket.part.isOperation(slots))
        assertFalse(bracket.part.isOperation(FeatureId("F1")), "the plate is a volume of its own")
    }

    @Test
    fun aCutsContextDrawsItsToolApartAndReachesOnlyWhatTheCutLeft() {
        bracket.view.enter(null, slots)
        val drawing = bracket.view.drawing
        assertEquals(listOf(Session.TOOL + slots.value), drawing.tools.map { it.id }, "the slots' tool, drawn on its own")
        assertTrue(drawing.scene.bodies.none { it.id.startsWith(Session.TOOL) }, "the tool is never painted or picked")
        assertEquals(setOf("F1", "F2"), drawing.scene.bodies.map { it.id }.toSet(), "the plate as the slots left it, the disc around it")
        val reached = drawing.scene.faces.filter { bracket.view.reaches(it) }.map { it.body }.toSet()
        assertEquals(setOf("F1"), reached, "only the faces of what the cut changed")
        assertTrue(
            drawing.scene.faces.any { it.body == "F1" && it.face.name.value.startsWith("F4.") },
            "the faces the slots made are there to work on",
        )
    }

    @Test
    fun aCutInsideAnElementOpensWithinItAndBackLeavesTheCutThenTheElement() {
        bracket.view.enter(boss, bore)
        val reached = bracket.view.shown.faces.filter { bracket.view.reaches(it) }.map { it.body }.toSet()
        assertEquals(setOf("F2"), reached, "the bore changed the disc alone")
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(null, bracket.view.operation)
        assertEquals(boss, bracket.view.editing, "Back leaves the cut first, to the element it is in")
        assertTrue(bracket.view.drawing.tools.isEmpty())
        assertTrue(workspace.runKeys("Escape"))
        assertEquals(null, bracket.view.editing)
    }

    @Test
    fun aDeletedOperationsContextCloses() {
        bracket.view.enter(null, slots)
        bracket.view.select(Selection.Feature(slots))
        assertTrue(workspace.runKeys("Delete"))
        assertEquals(null, bracket.view.operation)
        assertTrue(bracket.view.drawing.tools.isEmpty())
    }

    @Test
    fun theViewportDrawsTheToolAndThePathNamesTheCut() = runComposeUiTest {
        setContent { App(workspace) }
        onNodeWithTag(OPERATION_TOOL).assertDoesNotExist()
        bracket.view.enter(boss, bore)
        waitForIdle()
        onNodeWithTag(OPERATION_TOOL).assertExists()
        onNodeWithTag(EDITING_PATH).assertExists()
        assertTrue(workspace.runKeys("Escape"))
        waitForIdle()
        onNodeWithTag(OPERATION_TOOL).assertDoesNotExist()
    }

    @Test
    fun aDoubleClickOnACutsRowOpensItsContextEvenWhenTheFirstClickKeepsTheAppBusy() = runComposeUiTest {
        setContent { App(workspace) }
        val row = onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true))
        // The clock moves only by the frames asked for, so the clicks' own times stay as close as a user made them.
        mainClock.autoAdvance = false
        row.performMouseInput { click() }
        mainClock.advanceTimeByFrame()
        assertEquals(Selection.Feature(slots), bracket.view.selection)
        // What the first click picked is shown before the second click is handled, as a slow browser does.
        Thread.sleep(BUSY_MS)
        row.performMouseInput {
            advanceEventTime(SECOND_CLICK_MS)
            click()
        }
        mainClock.advanceTimeByFrame()
        assertEquals(slots, bracket.view.operation, "the two clicks came close together, however late the second was handled")
        assertEquals(Selection.Empty, bracket.view.selection)
    }

    private companion object {
        const val BUSY_MS = 600L
        const val SECOND_CLICK_MS = 80L
    }
}
