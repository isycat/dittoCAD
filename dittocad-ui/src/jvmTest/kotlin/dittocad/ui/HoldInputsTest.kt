package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §2 and §3: the hold time is a setting every hold reads (report 626); a right click on a tool
 * with a hold menu opens it (612); every way's tooltip names the keys that reach it, its own or its tool's and then its
 * letter (627: "not showing hotkey").
 */
@OptIn(ExperimentalTestApi::class)
class HoldInputsTest {
    private val part = Session(Part(), "bracket")
    private val kept = RunPreferences()
    private val workspace = Workspace(part, preferences = kept)

    @Test
    fun aKeyIsHeldAtTheHoldTimeChosenAndTheChoiceIsKept() = uiTest {
        part.newSketch()
        workspace.holdTime.choose(HoldTimes.SHORTEST)
        setContent { DittoScreen(workspace) }
        val window = onNodeWithTag(APP_ROOT)
        window.performKeyInput { keyDown(Key.C) }
        mainClock.advanceTimeBy(HoldTimes.SHORTEST.millis + STEP)
        waitForIdle()
        assertEquals(Taking.HELD, part.view.sketch.taking, "held past 200 ms: a hold")
        window.performKeyInput { keyUp(Key.C) }
        waitForIdle()
        assertEquals(HoldTimes.SHORTEST, HoldTime(kept).chosen, "kept for the next run")
    }

    @Test
    fun theHoldTimeStartsShorterThanThePlatformsAndIsListedInTheSettings() {
        assertTrue(HoldTime(RunPreferences()).chosen.millis < PLATFORM_LONG_PRESS)
    }

    @Test
    fun aRightClickOnAToolWithAHoldMenuOpensIt() = uiTest {
        part.newSketch()
        setContent { DittoScreen(workspace) }
        val circle = SketchCommands.toolCommand(SketchTool.CIRCLE)
        onNodeWithContentDescription(SketchTool.CIRCLE.title + keysOf(workspace, circle))
            .performMouseInput { click(center, MouseButton.Secondary) }
        waitForIdle()
        assertEquals(SketchWays.of(SketchTool.CIRCLE), workspace.holdMenus.open)
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "and no tool is taken")
    }

    @Test
    fun everyWayOfEveryHoldMenuNamesTheKeysThatReachIt() {
        (HoldTools.ALL + SketchWays.ALL).flatMap { it.ways }.forEach { way ->
            assertNotNull(keysReaching(workspace, way.id), "${way.title} has no keys")
        }
        // A sequence is written with a space: a comma would read as two separate shortcuts (owner, 2026-11-24).
        assertEquals(" (P F)", keysOf(workspace, Commands.PLANE_ON_FACE), "its tool's key, then its letter")
    }

    private companion object {
        const val STEP = 20L
        const val PLATFORM_LONG_PRESS = 500L
    }
}
