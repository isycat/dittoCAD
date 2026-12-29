package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.Density
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "N free" opens the list of what can still move (regression case 200): each named as the Elements panel names it, lit in
 * the drawing while the pointer is on it, picked by a click, added with Shift; nothing is picked by opening it.
 */
@OptIn(ExperimentalTestApi::class)
class FreeListTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    @Test
    fun theFreeCountOpensAListToLightAndPickFrom() = uiTest {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(10.0, 10.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        val free = freeItems(part, part.evaluation.sketches.getValue(sketch))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag(SKETCH_FREEDOM).performClick()
        waitForIdle()
        assertEquals(emptyList(), part.view.sketch.picked, "opening the list picks nothing")
        val rows = onAllNodes(hasTestTag(FREE_ROW)).assertCountEquals(free.size)
        rows[0].performMouseInput { moveTo(center) }
        waitForIdle()
        assertEquals(free[0], part.view.sketch.hovered, "the row under the pointer lights its item")
        rows[0].performMouseInput { click(centerLeft + Offset(16f, 0f)) }
        waitForIdle()
        assertEquals(listOf(free[0]), part.view.sketch.picked)
        onNodeWithTag(SKETCH_FREEDOM).performKeyInput { keyDown(Key.ShiftLeft) }
        rows[1].performMouseInput { click(centerLeft + Offset(16f, 0f)) }
        waitForIdle()
        assertEquals(listOf(free[0], free[1]), part.view.sketch.picked, "Shift adds")
    }

    @Test
    fun theSketchBarOffersSweepsOnlyForNothingOrRegionsAndLeavesFreedomAndSplitToTheInspectorAndMenu() = uiTest {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(10.0, 10.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        // A window wide enough for the whole bar.
        setContent { CompositionLocalProvider(LocalDensity provides Density(0.6f)) { DittoScreen(workspace) } }
        waitForIdle()
        fun onBar(words: String) = onAllNodes(hasContentDescription(words, substring = true) and hasAnyAncestor(hasTestTag(SKETCH_BAR)))
            .fetchSemanticsNodes().isNotEmpty()
        assertTrue(onBar(Sweep.EXTRUDE.title), "nothing picked: the sketch can be extruded")
        assertTrue(onBar(Sweep.REVOLVE.title), "and revolved, from the bar (report 502)")
        assertTrue(onBar(Sweep.SWEEP.title), "and swept, its path picked next where there is none yet")
        assertFalse(onBar("Split into a sketch"), "splitting is on the curves' menu, not the bar")
        assertFalse(onAllNodes(hasTestTag(SKETCH_FREEDOM) and hasAnyAncestor(hasTestTag(SKETCH_BAR))).fetchSemanticsNodes().isNotEmpty())
        onNodeWithTag(SKETCH_FREEDOM).assertExists()
        part.view.sketch.picked = listOf(freeItems(part, part.evaluation.sketches.getValue(sketch)).first())
        waitForIdle()
        assertFalse(onBar(Sweep.EXTRUDE.title), "a point or a curve picked: no extrude")
    }
}
