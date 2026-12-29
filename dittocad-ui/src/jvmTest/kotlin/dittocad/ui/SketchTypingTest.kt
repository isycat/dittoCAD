package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import dittocad.code.units.Quantity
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SketchTypingTest {
    private val session = Session(Part().withParameter("bore", "10 mm"), "bracket")
    private val mode = session.view.sketch
    private val feature = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pixel(x: Double, y: Double): Offset {
        val at = checkNotNull(camera.project(Vec3(x, y, 0.0), size.first, size.second)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun pointer() = SketchPointer(session, feature, camera, size, reach = 8f)

    private fun start(tool: SketchTool) {
        session.newSketch()
        mode.use(tool)
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().hover(pixel(30.0, 40.0))
    }

    private fun type(value: String) = value.forEach { assertTrue(session.typeSize(it)) }

    private fun drawn() = checkNotNull(sketchOf(session, feature))

    private fun sizes() = liveSizes(mode).map { it.text }

    @Test
    fun radiusFollowsEveryDigitThenReturnsToTheLatestPointer() {
        start(SketchTool.CIRCLE)
        type("1")
        assertEquals(listOf("R 1"), sizes())
        type("0")
        assertEquals(listOf("R 10"), sizes())
        pointer().hover(pixel(0.0, 25.0))
        assertEquals(10.0, checkNotNull(mode.previewPoint()).length, 1e-6)
        assertEquals(listOf("R 10"), sizes())
        assertTrue(drawn().curves.isEmpty())
        session.untypeSize()
        assertEquals(listOf("R 1"), sizes())
        session.untypeSize()
        assertNull(mode.typed)
        assertEquals(mode.pointer, mode.previewPoint())
        assertEquals(listOf("R 25"), sizes())
    }

    @Test
    fun aLetterKeepsItsKeyUntilAFieldIsOpen() {
        start(SketchTool.CIRCLE)
        assertFalse(session.typeSize('l'), "the line tool's key, with a parameter in the document too")
        assertNull(mode.drawingInput)
        assertTrue(session.nextDrawingSize())
        type("bore")
        assertEquals(listOf("R 10"), sizes())
    }

    @Test
    fun tabOpensTheFirstFieldAndAClickWithNothingTypedDrawsToThePointer() {
        start(SketchTool.RECTANGLE)
        assertTrue(session.nextDrawingSize())
        assertEquals(0, mode.drawingInput?.active)
        pointer().click(pixel(20.0, 12.0), adding = false)
        assertEquals(4, drawn().curves.size)
        assertNull(mode.drawingInput)
        assertTrue(drawn().constraints.none { it is SketchConstraint.HorizontalDistance })
    }

    @Test
    fun aParameterDrivesThePreviewAndIsKeptAsWritten() {
        start(SketchTool.CIRCLE)
        assertTrue(session.nextDrawingSize())
        type("bore")
        assertEquals(listOf("R 10"), sizes())
        type(" /")
        assertFalse(session.placeTyped())
        type(" 2")
        assertEquals(listOf("R 5"), sizes())
        assertTrue(session.placeTyped())
        assertEquals("bore / 2", drawn().constraints.filterIsInstance<SketchConstraint.Radius>().single().value)
    }

    @Test
    fun movingThePointerDoesNotReadTheParametersAgain() {
        start(SketchTool.CIRCLE)
        fun reads(count: Int): Int {
            val bore = session.evaluation.parameters.inScope.getValue("bore")
            val parameters = (1..count).associate { "other$it" to bore } + ("bore" to bore)
            var reads = 0
            val counted = object : Map<String, Quantity> by parameters {
                override fun get(key: String): Quantity? {
                    reads++
                    return parameters[key]
                }
            }
            mode.drawingInput = DrawingInput(mode.tool, "bore", 0, counted)
            val initial = reads
            assertTrue(initial > 0)
            pointer().hover(pixel(25.0, 10.0))
            assertEquals(listOf("R 10"), sizes())
            assertEquals(initial, reads)
            return reads
        }
        assertEquals(reads(10), reads(1_000))
    }

    @Test
    fun lineLengthLeavesDirectionFreeUntilAnAngleIsTyped() {
        start(SketchTool.LINE)
        type("10")
        assertEquals(listOf("10"), sizes())
        pointer().hover(pixel(0.0, 30.0))
        assertEquals(10.0, checkNotNull(mode.previewPoint()).y, 1e-6)
        assertTrue(session.nextDrawingSize())
        type("30")
        val end = checkNotNull(mode.previewPoint())
        assertEquals(5.0, end.y, 1e-6)
        pointer().hover(pixel(-20.0, -10.0))
        assertEquals(end, mode.previewPoint())
        assertTrue(session.placeTyped())
        assertEquals("10 mm", drawn().constraints.filterIsInstance<SketchConstraint.Distance>().single().value)
        assertEquals("30 deg", drawn().constraints.filterIsInstance<SketchConstraint.Angle>().single().value)
    }

    @Test
    fun tabMovesBetweenIndependentRectangleDimensions() {
        start(SketchTool.RECTANGLE)
        type("10")
        pointer().hover(pixel(60.0, 20.0))
        assertEquals(listOf("10", "20"), sizes())
        assertTrue(session.nextDrawingSize())
        type("8")
        pointer().hover(pixel(40.0, 50.0))
        assertEquals(listOf("10", "8"), sizes())
        assertTrue(session.nextDrawingSize())
        repeat(2) { session.untypeSize() }
        assertEquals(listOf("40", "8"), sizes())
        assertTrue(session.placeTyped())
        assertTrue(drawn().constraints.none { it is SketchConstraint.HorizontalDistance })
        assertEquals("8 mm", drawn().constraints.filterIsInstance<SketchConstraint.VerticalDistance>().single().value)
    }

    @Test
    fun aSlotTakesItsCentreDistanceThenItsFullWidth() {
        start(SketchTool.SLOT)
        type("10")
        assertEquals(listOf("10"), sizes())
        assertTrue(session.placeTyped())
        pointer().hover(pixel(30.0, 10.0))
        type("4")
        assertEquals(listOf("4"), sizes())
        assertTrue(session.placeTyped())
        assertEquals(listOf("10 mm", "4 mm"), drawn().constraints.filterIsInstance<SketchConstraint.Distance>().map { it.value })
    }

    @Test
    fun tabTransfersTheFocusedFieldAndEnterHoldsBothSides() = uiTest {
        val workspace = Workspace(session)
        start(SketchTool.RECTANGLE)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.One) }
        val field = onNode(textOf(hasTestTag(SIZE_EDITOR)))
        field.assertIsFocused().performTextInput("0")
        field.assertTextEquals("10")
        field.performKeyInput { pressKey(Key.Tab) }
        field.assertIsFocused().performTextInput("8")
        field.assertTextEquals("8")
        assertEquals(listOf("10", "8"), sizes())
        field.performKeyInput { pressKey(Key.Enter) }
        field.assertDoesNotExist()
        assertEquals("10 mm", drawn().constraints.filterIsInstance<SketchConstraint.HorizontalDistance>().single().value)
        assertEquals("8 mm", drawn().constraints.filterIsInstance<SketchConstraint.VerticalDistance>().single().value)
    }

    @Test
    fun theFocusedFieldReplacesTheRadiusLabelAndStaysInsideTheView() = uiTest {
        start(SketchTool.CIRCLE)
        pointer().hover(pixel(50.0, 0.0))
        type("50")
        setContent {
            MaterialTheme {
                Box(Modifier.size(size.first.dp, size.second.dp).testTag("view")) {
                    Dimensions(
                        emptyList(),
                        camera,
                        size.first,
                        size.second,
                        live = drawingSizes(session),
                        liveEditing = mode.drawingInput?.dimensionIndex,
                        liveField = { DrawingSizeField(session) },
                    )
                }
            }
        }
        val field = onNode(textOf(hasTestTag(SIZE_EDITOR)))
        field.assertIsFocused().assertTextEquals("50")
        val view = onNodeWithTag("view").fetchSemanticsNode().boundsInRoot
        val middle = field.fetchSemanticsNode().boundsInRoot.center - view.topLeft
        assertTrue((middle - pixel(25.0, 0.0)).getDistance() <= 1f)
        field.performTextInput("0")
        val edge = field.fetchSemanticsNode().boundsInRoot
        assertTrue(edge.right <= view.right && edge.left > view.center.x)
        field.performKeyInput { pressKey(Key.Escape) }
        field.assertDoesNotExist()
        assertEquals(mode.pointer, mode.previewPoint())
        runOnIdle { type("10") }
        field.performKeyInput { pressKey(Key.Enter) }
        field.assertDoesNotExist()
        assertEquals(10.0, (drawn().curves.single() as SketchCurve.Circle).radius, 1e-6)
        assertEquals("10 mm", drawn().constraints.filterIsInstance<SketchConstraint.Radius>().single().value)
    }
}
