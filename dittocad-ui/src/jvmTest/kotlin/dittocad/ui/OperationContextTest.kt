package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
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
    fun everyVolumeHasAContextOfItsOwnAndOnlyOperationsATool() {
        assertTrue(bracket.hasContext(bore))
        assertTrue(bracket.hasContext(slots))
        assertTrue(bracket.hasContext(FeatureId("F1")), "the plate, an extrusion, as a cut")
        assertTrue(bracket.part.isOperation(slots))
        assertFalse(bracket.part.isOperation(FeatureId("F1")), "the plate is a volume of its own, with no tool")
    }

    @Test
    fun anExtrusionsContextDrawsItsVolumeAndReachesOnlyIt() {
        val plate = FeatureId("F1")
        bracket.view.enter(null, plate)
        assertEquals(plate, bracket.view.operation)
        assertTrue(bracket.view.drawing.tools.isEmpty(), "an extrusion of its own has no tool")
        val reached = bracket.view.shown.faces.filter { bracket.view.reaches(it) }.map { it.body }.toSet()
        assertEquals(setOf("F1"), reached, "the plate alone")
    }

    @Test
    fun aCutsContextPaintsItsToolSeeThroughAndReachesItAndWhatTheCutLeft() {
        bracket.view.enter(null, slots)
        val drawing = bracket.view.drawing
        val tool = Session.TOOL + slots.value
        assertEquals(listOf(tool), drawing.tools.map { it.id }, "the slots' tool")
        val bodies = drawing.scene.bodies.map { it.id }.toSet()
        assertEquals(setOf("F1", "F2", tool), bodies, "the plate as the slots left it, the disc, the tool")
        assertTrue(drawing.seeThrough(tool), "painted see-through")
        assertFalse(drawing.seeThrough("F1"))
        val reached = drawing.scene.faces.filter { bracket.view.reaches(it) }.map { it.body }.toSet()
        assertEquals(setOf("F1", "F2", tool), reached, "the tool's faces, what the cut changed, and the disc it could cut too (report 285)")
        assertTrue(
            drawing.scene.faces.any { it.body == "F1" && it.face.name.value.startsWith("F4.") },
            "the faces the slots made are there to work on",
        )
    }

    @Test
    fun aCutInsideAnElementOpensWithinItAndBackLeavesTheCutThenTheElement() {
        bracket.view.enter(boss, bore)
        val reached = bracket.view.shown.faces.filter { bracket.view.reaches(it) }.map { it.body }.toSet()
        assertEquals(setOf("F2", Session.TOOL + bore.value), reached, "the bore changed the disc alone; its tool is reached too")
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
    fun thePathNamesTheCut() = runComposeUiTest {
        setContent { App(workspace) }
        bracket.view.enter(boss, bore)
        waitForIdle()
        onNodeWithTag(EDITING_PATH).assertExists()
        assertTrue(workspace.runKeys("Escape"))
        assertTrue(workspace.runKeys("Escape"))
        waitForIdle()
        onNodeWithTag(EDITING_PATH).assertDoesNotExist()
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
        assertEquals(Selection.Feature(slots), bracket.view.selection, "what opened is selected (report 327)")
    }

    @Test
    fun aDoubleClickOnAnExtrusionsRowOpensItsContextAsACutsDoes() = runComposeUiTest {
        setContent { App(workspace) }
        val row = onNode(hasTestTag(VOLUME_ROW) and hasText("plate", substring = true))
        row.performMouseInput { doubleClick() }
        waitForIdle()
        assertEquals(FeatureId("F1"), bracket.view.operation, "the plate opened in its own context")
        onNodeWithTag(EDITING_PATH).assertExists()
    }

    private companion object {
        const val BUSY_MS = 600L
        const val SECOND_CLICK_MS = 80L
    }
}
