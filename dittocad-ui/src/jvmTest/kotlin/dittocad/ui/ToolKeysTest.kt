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
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §2: a tool tapped is used once and ends, but a line repeats as the setting says; held past the
 * long-press time it is used as often as wanted and ends as its key is let go; a key's repeats while held run nothing
 * again. A sketch tool with ways held and let go unused opens its menu. A construction tool acts as its key is let go
 * when tapped, as a click does, and opens when held.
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
    fun aConstructionToolActsAsItsKeyIsLetGoOrOpensWhenHeld() {
        val before = part.part.features.size
        keys.down(workspace, "P", Commands.ADD_PLANE)
        assertNull(part.openTool(), "nothing until it is let go")
        keys.up(workspace, "P")
        assertIs<OpenTool.Construct>(part.openTool(), "tapped with nothing picked: the tool opens, as a click on it does")
        assertNull(workspace.holdMenus.open)
        part.cancelTool()
        keys.down(workspace, "P", Commands.ADD_PLANE)
        keys.recognise(workspace, checkNotNull(keys.held))
        assertTrue(keys.holding(Commands.ADD_PLANE), "held: its button lights")
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "and its hold menu opens at once")
        assertNull(part.openTool(), "no tool behind it")
        keys.up(workspace, "P")
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "let go, the menu stays to choose from")
        assertEquals(before, part.part.features.size)
    }

    @Test
    fun everySketchToolWithAHoldMenuHeldAndLetGoUnusedOpensIt() {
        part.newSketch()
        SketchWays.ALL.forEach { menu ->
            keys.down(workspace, "K", menu.tool)
            keys.recognise(workspace, checkNotNull(keys.held))
            keys.up(workspace, "K")
            assertEquals(menu, workspace.holdMenus.open, "${menu.tool}: held and let go unused, its menu opens")
            workspace.holdMenus.close()
            part.view.sketch.use(SketchTool.SELECT)
        }
    }

    @Test
    fun aSketchToolHeldAndLetGoUnusedOpensItsMenuAndUsedDoesNot() {
        part.newSketch()
        val circle = SketchCommands.toolCommand(SketchTool.CIRCLE)
        keys.down(workspace, "C", circle)
        keys.recognise(workspace, checkNotNull(keys.held))
        keys.up(workspace, "C")
        assertEquals(SketchWays.of(SketchTool.CIRCLE), workspace.holdMenus.open, "held and let go unused: its menu, to choose a way")
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "and the tool held ends")
        workspace.holdMenus.keys(workspace, "3")
        assertEquals(SketchTool.CIRCLE_3_POINTS, part.view.sketch.tool, "a way's letter takes it")
        part.view.sketch.use(SketchTool.SELECT)
        keys.down(workspace, "C", circle)
        keys.recognise(workspace, checkNotNull(keys.held))
        circle(0.0)
        circle(20.0)
        keys.up(workspace, "C")
        assertEquals(2, curves(), "held: as many circles as wanted")
        assertNull(workspace.holdMenus.open, "used while held: no menu")
        keys.down(workspace, "C", circle)
        keys.recognise(workspace, checkNotNull(keys.held))
        click(40.0, 0.0)
        keys.up(workspace, "C")
        assertNull(workspace.holdMenus.open, "a circle begun counts as used")
        assertEquals(SketchTool.SELECT, part.view.sketch.tool)
    }

    @Test
    fun keysPressedOnTheWindowTapAndHold() = uiTest {
        part.newSketch()
        setContent { DittoScreen(workspace) }
        val window = onNodeWithTag(APP_ROOT)
        window.performKeyInput { keyDown(Key.C) }
        mainClock.advanceTimeBy(LONG_PRESS)
        waitForIdle()
        assertEquals(Taking.HELD, part.view.sketch.taking, "still down at the long-press time: a hold")
        window.performKeyInput { keyUp(Key.C) }
        waitForIdle()
        assertEquals(SketchTool.SELECT, part.view.sketch.tool, "let go, the tool ends")
        assertNull(keys.held)
        assertEquals(SketchWays.of(SketchTool.CIRCLE), workspace.holdMenus.open, "held and let go unused: its menu opens")
        workspace.popups.closeNewest()
        waitForIdle()
        assertNull(workspace.holdMenus.open, "Escape closes it")
        window.performKeyInput { pressKey(Key.C) }
        waitForIdle()
        assertEquals(SketchTool.CIRCLE, part.view.sketch.tool)
        assertEquals(Taking.ONCE, part.view.sketch.taking, "a tap takes it for one use")
    }

    private companion object {
        const val LONG_PRESS = 2_000L
    }
}
