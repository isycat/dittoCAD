package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §2: a tool tapped is used once and ends, but a line repeats as the setting says; held past the
 * long-press time it is used as often as wanted and ends as its key is let go; a key's repeats while held run nothing
 * again. A tool with a hold menu acts as its key is let go: tapped, as a click does; held, by opening its menu.
 */
@OptIn(ExperimentalTestApi::class)
class ToolKeysTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600
    private val keys = workspace.heldKeys

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun click(x: Double, y: Double) = pointer().click(
        camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) },
        adding = false,
    )

    private fun curves() = (part.part.feature(sketch).definition as SketchFeature).sketch.curves.size

    private fun circle(x: Double) {
        click(x, 0.0)
        click(x + 5.0, 0.0)
    }

    @Test
    fun aTappedToolDrawsOnceAndAHeldOneUntilLetGo() {
        part.newSketch()
        assertTrue(keys.down(workspace, "C", SketchCommands.toolCommand(SketchTool.CIRCLE)))
        keys.up(workspace, "C")
        circle(0.0)
        assertEquals(1, curves())
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "tapped: one circle, then the tool ends")

        keys.down(workspace, "C", SketchCommands.toolCommand(SketchTool.CIRCLE))
        keys.down(workspace, "C", SketchCommands.toolCommand(SketchTool.CIRCLE))
        keys.recognise(workspace, checkNotNull(keys.held))
        circle(20.0)
        circle(40.0)
        assertEquals(3, curves(), "held: as many circles as wanted")
        assertEquals(SketchTool.CIRCLE, part.view.sketch.tool)
        keys.up(workspace, "C")
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "let go: the tool ends, leaving what it drew")
    }

    @Test
    fun aTappedLineRepeatsAsTheSettingSays() {
        part.newSketch()
        keys.down(workspace, "L", SketchCommands.toolCommand(SketchTool.LINE))
        keys.up(workspace, "L")
        click(0.0, 0.0)
        click(10.0, 0.0)
        click(10.0, 10.0)
        assertEquals(2, curves())
        assertEquals(SketchTool.LINE, part.view.sketch.tool, "on at first: the lines go on joined")
        workspace.modelling.lineRepeats(false, workspace.documents)
        part.view.sketch.use(SketchTool.SELECT)
        keys.down(workspace, "L", SketchCommands.toolCommand(SketchTool.LINE))
        keys.up(workspace, "L")
        click(30.0, 0.0)
        click(40.0, 0.0)
        assertEquals(3, curves())
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "off: one line, then the tool ends")
    }

    @Test
    fun aHoldMenuToolActsAsItsKeyIsLetGo() {
        val before = part.part.features.size
        keys.down(workspace, "P", Commands.ADD_PLANE)
        assertEquals(before, part.part.features.size, "nothing until it is let go")
        keys.up(workspace, "P")
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "tapped with nothing picked: its menu, as a click on the tool opens")
        workspace.holdMenus.close()
        keys.down(workspace, "P", Commands.ADD_PLANE)
        keys.recognise(workspace, checkNotNull(keys.held))
        assertTrue(keys.holding(Commands.ADD_PLANE), "held: its button lights")
        keys.up(workspace, "P")
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "and its menu opens as it is let go")
        assertEquals(before, part.part.features.size)
    }

    @Test
    fun keysPressedOnTheWindowTapAndHold() = uiTest {
        part.newSketch()
        setContent { App(workspace) }
        val window = onNodeWithTag(APP_ROOT)
        window.performKeyInput { keyDown(Key.C) }
        mainClock.advanceTimeBy(LONG_PRESS)
        waitForIdle()
        assertEquals(Taking.HELD, part.view.sketch.taking, "still down at the long-press time: a hold")
        window.performKeyInput { keyUp(Key.C) }
        waitForIdle()
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "let go, the tool ends")
        assertNull(keys.held)
        window.performKeyInput { pressKey(Key.C) }
        waitForIdle()
        assertEquals(SketchTool.CIRCLE, part.view.sketch.tool)
        assertEquals(Taking.ONCE, part.view.sketch.taking, "a tap takes it for one use")
    }

    private companion object {
        const val LONG_PRESS = 2_000L
    }
}
