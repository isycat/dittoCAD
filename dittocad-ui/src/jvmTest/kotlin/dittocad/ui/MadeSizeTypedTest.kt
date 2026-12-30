package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A size typed for what a sketch tool just made: a corner, an offset or a pattern, in the field a drawn curve's size has. */
@OptIn(ExperimentalTestApi::class)
class MadeSizeTypedTest {
    private val session = Session(Part().withParameter("wall", "3 mm"), "bracket")
    private val workspace = Workspace(session)
    private val mode = session.view.sketch
    private val feature = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pixel(x: Double, y: Double): Offset {
        val at = checkNotNull(camera.project(Vec3(x, y, 0.0), size.first, size.second)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun pointer() = SketchPointer(session, feature, camera, size, reach = 8f)

    private fun click(x: Double, y: Double) = pointer().click(pixel(x, y), adding = false)

    private fun drawn() = checkNotNull(sketchOf(session, feature))

    private fun type(text: String) = text.forEach { assertTrue(session.typeSize(it), "'$it' types") }

    /** A 30 by 20 rectangle from the origin, its top right corner clicked with [tool]. */
    private fun corner(tool: SketchTool) {
        session.newSketch()
        mode.use(SketchTool.RECTANGLE)
        click(0.0, 0.0)
        click(30.0, 20.0)
        mode.use(tool)
        click(30.0, 20.0)
    }

    private fun radii() = drawn().constraints.filterIsInstance<SketchConstraint.Radius>().map { it.value }

    private fun distances() = drawn().constraints.filterIsInstance<SketchConstraint.Distance>().map { it.value }

    private fun offsets() = drawn().constraints.filterIsInstance<SketchConstraint.Offset>().map { it.value }.distinct()

    private fun circles() = drawn().curves.filterIsInstance<SketchCurve.Circle>()

    private fun pattern() {
        session.newSketch()
        session.editSketch(feature) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(3.0, 0.0)) }
        mode.pick(SketchItem.Curve(circles().single().id), adding = false)
        assertTrue(workspace.runCommand(SketchCommands.LINEAR_PATTERN))
    }

    @Test
    fun aFilletFollowsEveryCharacterAndEscapeGivesItsFirstRadiusBack() {
        corner(SketchTool.FILLET)
        val first = radii()
        type("5")
        assertEquals(listOf("5 mm"), radii())
        type(".5")
        assertEquals(listOf("5.5 mm"), radii())
        session.dropTyped()
        assertEquals(first, radii())
        assertNull(mode.typed)
        type("4")
        assertTrue(session.placeTyped())
        assertFalse(session.typeSize('3'), "closed, it takes no more keys")
        session.undo()
        assertEquals(first, radii(), "all that was typed is one step")
        session.undo()
        assertEquals(emptyList(), radii())
    }

    @Test
    fun aChamferTakesAParameterOnceItsFieldIsOpen() {
        corner(SketchTool.CHAMFER)
        val first = distances()
        assertFalse(session.typeSize('w'), "a letter keeps its own key")
        assertTrue(session.nextDrawingSize())
        type("wall")
        assertEquals("wall", distances().last())
        type(" *")
        assertFalse(session.placeTyped(), "no size yet")
        assertEquals(first, distances())
        type(" 2")
        assertTrue(session.placeTyped())
        assertEquals("wall * 2", distances().last())
    }

    @Test
    fun aClickKeepsTheTypedRadiusAndRoundsTheNextCorner() {
        corner(SketchTool.FILLET)
        type("4")
        click(0.0, 20.0)
        assertEquals("4 mm", radii().first())
        assertEquals(2, radii().size)
        assertNull(mode.typed)
    }

    @Test
    fun anotherToolKeepsTheTypedRadiusAsOneStep() {
        corner(SketchTool.FILLET)
        val first = radii()
        type("4")
        mode.use(SketchTool.LINE)
        assertEquals(listOf("4 mm"), radii())
        assertNull(mode.typed)
        session.undo()
        assertEquals(first, radii())
    }

    @Test
    fun anOffsetKeepsWhatIsTypedAsThePointerMovesAndFollowsItAgainOnceEmptied() {
        corner(SketchTool.OFFSET)
        mode.offsetting?.let { session.cancelOffset() }
        click(15.0, 0.0)
        pointer().hover(pixel(15.0, -5.0))
        type("2")
        assertEquals(listOf("2 mm"), offsets())
        pointer().hover(pixel(15.0, -8.0))
        assertEquals(listOf("2 mm"), offsets())
        session.untypeSize()
        assertNull(mode.typed)
        pointer().hover(pixel(15.0, -4.0))
        assertNotNull(mode.offsetting)
        assertTrue(offsets().single().startsWith("4"), "${offsets()}")
        type("3")
        click(15.0, -9.0)
        assertNull(mode.offsetting)
        assertEquals(listOf("3 mm"), offsets())
        session.undo()
        assertEquals(emptyList(), offsets(), "one step takes the whole offset back")
    }

    @Test
    fun aPatternsCountFollowsEveryCharacterAndTabGoesToItsStep() {
        pattern()
        val first = circles().size
        type("4")
        assertEquals(4, circles().size)
        type("0")
        assertEquals(40, circles().size)
        session.untypeSize()
        assertEquals(4, circles().size)
        assertTrue(session.nextDrawingSize())
        type("12")
        assertEquals("12 mm", drawn().constraints.filterIsInstance<SketchConstraint.LinearPattern>().single().value)
        assertEquals(4, circles().size)
        assertTrue(session.placeTyped())
        assertFalse(session.typeSize('3'), "placed, it waits no more")
        session.undo()
        assertEquals(first, circles().size, "all that was typed is one step")
    }

    @Test
    fun theFieldTakesTheKeysAndNothingIsWrittenElsewhere() = uiTest {
        corner(SketchTool.FILLET)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Four) }
        val field = onNode(textOf(hasTestTag(SIZE_EDITOR)))
        field.assertIsFocused().assertTextEquals("4")
        onNodeWithTag(HEADS_UP).assertDoesNotExist()
        field.performTextInput(".5")
        field.assertTextEquals("4.5")
        assertEquals(listOf("4.5 mm"), radii())
        field.performKeyInput { pressKey(Key.Enter) }
        field.assertDoesNotExist()
        assertEquals(listOf("4.5 mm"), radii())
    }

    @Test
    fun escapeInTheFieldClosesItAndKeepsTheTool() = uiTest {
        corner(SketchTool.CHAMFER)
        val first = distances()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Four) }
        onNode(textOf(hasTestTag(SIZE_EDITOR))).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals(first, distances())
        assertEquals(SketchTool.CHAMFER, mode.tool)
        onRoot().performKeyInput { pressKey(Key.Five) }
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals(first, distances(), "closed, it takes no more keys")
        click(0.0, 20.0)
        onRoot().performKeyInput { pressKey(Key.Five) }
        onNodeWithTag(SIZE_EDITOR).assertExists("the next corner made waits for its size again")
    }

    @Test
    fun aPickedPatternsClosedCountTakesNoMoreKeysUntilItIsPickedAgain() = uiTest {
        pattern()
        assertTrue(session.typeSize('4'))
        assertTrue(session.placeTyped())
        val index = drawn().constraints.indexOfFirst { it is SketchConstraint.LinearPattern }
        mode.pick(SketchItem.Constraint(index), adding = false)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Six) }
        assertEquals(6, circles().size)
        onNode(textOf(hasTestTag(SIZE_EDITOR))).performKeyInput { pressKey(Key.Escape) }
        assertEquals(4, circles().size)
        onRoot().performKeyInput { pressKey(Key.Five) }
        onNodeWithTag(SIZE_EDITOR).assertDoesNotExist()
        assertEquals(4, circles().size)
        mode.pick(SketchItem.Constraint(index), adding = false)
        onRoot().performKeyInput { pressKey(Key.Five) }
        assertEquals(5, circles().size)
    }
}
