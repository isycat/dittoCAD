package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every docked bar keeps to the window however narrow, and what does not fit is under More, not lost. */
@OptIn(ExperimentalTestApi::class)
class BarWidthTest {
    @Test
    fun aSketchsBarInANarrowWindowKeepsToItAndPutsWhatIsBeyondUnderMore() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { Box(Modifier.size(NARROW.dp, TALL.dp)) { DittoScreen(workspace) } }
        session.newSketch()
        waitForIdle()
        val window = onNodeWithTag(APP_ROOT).fetchSemanticsNode().boundsInRoot
        val tools = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(SKETCH_BAR))).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue(tools.all { it.left >= window.left && it.right <= window.right }, "the tools $tools keep to the window $window")
        checkClearance(workspace)
        onNode(hasContentDescription("More") and hasAnyAncestor(hasTestTag(SKETCH_BAR))).performClick()
        waitForIdle()
        onNodeWithText("Fixed").assertExists()
    }

    /** A list of many volumes runs down to the view's foot at the left, and the inspector docked low moves the eye: the bar has the room between. */
    @Test
    fun whatASketchIsMadeIntoStaysOutBetweenPanelsAtBothSides() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), lowPanels())
        val session = checkNotNull(workspace.front)
        var wide by mutableStateOf(WIDTHS.first())
        setContent { Box(Modifier.size(wide.dp, TALL.dp)) { DittoScreen(workspace) } }
        session.newSketch()
        for (width in WIDTHS) {
            wide = width
            waitForIdle()
            checkClearance(workspace)
            val tools = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(SKETCH_BAR))).fetchSemanticsNodes()
            val said = tools.flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            for (making in listOf(Sweep.EXTRUDE, Sweep.CUT, Sweep.REVOLVE, Sweep.SWEEP).map { it.title } + "Finish") {
                assertTrue(said.any { it.startsWith(making) }, "$making at $width wide: $said")
            }
            assertTrue(said.any { it.startsWith(SketchTool.SELECT.title) }, "and the first tool at $width wide: $said")
            val room =
                checkNotNull(workspace.panels.bounds(Panel.ELEMENTS)).right..onNodeWithTag(VIEW_MENU).fetchSemanticsNode().boundsInRoot.left
            assertTrue(
                tools.all {
                    it.boundsInRoot.left in room && it.boundsInRoot.right in room
                },
                "the bar stands in $room at $width wide",
            )
        }
    }

    @Test
    fun resizingTheSketchLeavesRoomForTheStatusAndTheViewMenu() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session, lowPanels())
        var size by mutableStateOf(1440 to 900)
        val scale = 0.5f
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                Box(Modifier.size(size.first.dp, size.second.dp)) { DittoScreen(workspace) }
            }
        }
        session.newSketch()
        for (window in listOf(1440 to 900, NARROW to TALL, 1920 to 1080)) {
            size = window
            waitForIdle()
            val bounds = onNodeWithTag(APP_ROOT).fetchSemanticsNode().boundsInRoot
            assertEquals(size.first * scale, bounds.width)
            checkClearance(workspace)
        }
    }

    private fun lowPanels() = RunPreferences().apply {
        this["panel-places"] = "Left|||false||elements|elements\nRight|||false||inspector|inspector\nlow|elements,inspector"
    }

    private fun ComposeUiTest.checkClearance(workspace: Workspace) {
        val status = onNodeWithTag(STATUS_LINE).fetchSemanticsNode().boundsInRoot
        val eye = onNodeWithTag(VIEW_MENU).fetchSemanticsNode().boundsInRoot
        val panels = Panel.entries.mapNotNull(workspace.panels::bounds)
        val bar = onNodeWithTag(SKETCH_BAR).onChildren().fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue(status.width > 0f && eye.width > 0f && !status.overlaps(eye), "status $status and eye $eye")
        assertTrue(panels.none { it.overlaps(status) || it.overlaps(eye) }, "panels $panels clear $status and $eye")
        assertTrue(bar.isNotEmpty())
        for (box in panels + status + eye) {
            assertTrue(bar.none { it.overlaps(box) }, "the sketch bar $bar clears $box")
        }
    }

    private companion object {
        const val NARROW = 480
        const val TALL = 600
        val WIDTHS = listOf(1600, 1280, 1000)
    }
}
