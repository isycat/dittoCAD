package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Typing a size while a tool draws places the next point at it and dimensions it (UI/UX report 3c): a line's length,
 * a circle's or an arc's radius, a rectangle's width and height; a bare number in the unit shown.
 */
@OptIn(ExperimentalTestApi::class)
class TypedSizesTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun shown() = sketchSizesShown(definition(), solved(), emptyMap()).map { it.shown }

    private fun type(text: String) = text.forEach { part.typeSize(it) }

    /** The sketch open, [key]'s tool, its first point at (10, 10), the pointer at [toward]. */
    private fun started(key: String, toward: Vec2) {
        part.newSketch()
        workspace.runKeys(key)
        pointer().click(pixel(10.0, 10.0), adding = false)
        pointer().hover(pixel(toward.x, toward.y))
    }

    @Test
    fun aLengthTypedPlacesTheLinesEndAlongThePointerAndHoldsIt() {
        started("L", Vec2(50.0, 40.0))
        type("25")
        assertEquals("25", part.view.sketch.typed)
        assertEquals(true, part.placeTyped())
        val line = definition().curves.single() as SketchCurve.Line
        val (a, b) = solved().geometry.points.let { it.getValue(line.start) to it.getValue(line.end) }
        assertEquals(25.0, a.distanceTo(b), 1e-9)
        val way = (b - a) * (1.0 / 25.0)
        assertEquals(0.0, way.distanceTo(Vec2(40.0, 30.0) * (1.0 / 50.0)), 1e-6, "along the way the pointer is")
        assertEquals("25 mm", definition().constraints.filterIsInstance<SketchConstraint.Distance>().single().value)
        assertEquals(1, part.view.sketch.placed.size, "the line goes on from its end")
        assertNull(part.view.sketch.typed)
    }

    @Test
    fun aRadiusTypedDrawsTheCircleAndHoldsIt() {
        started("C", Vec2(30.0, 10.0))
        type("7.5")
        part.placeTyped()
        val circle = definition().curves.single() as SketchCurve.Circle
        assertEquals(7.5, solved().geometry.radii.getValue(circle.id), 1e-9)
        assertEquals("7.5 mm", definition().constraints.filterIsInstance<SketchConstraint.Radius>().single().value)
    }

    @Test
    fun aWidthAndHeightTypedDrawTheRectangleAndHoldBoth() {
        started("R", Vec2(40.0, 30.0))
        type("12, 8")
        part.placeTyped()
        val points = solved().geometry.points.filterKeys { it != dittocad.model.document.SketchPointId.ORIGIN }.values
        val xs = points.map { it.x }.distinct().sorted()
        val ys = points.map { it.y }.distinct().sorted()
        assertEquals(12.0, xs.last() - xs.first(), 1e-9)
        assertEquals(8.0, ys.last() - ys.first(), 1e-9)
        assertEquals("12 mm", definition().constraints.filterIsInstance<SketchConstraint.HorizontalDistance>().single().value)
        assertEquals("8 mm", definition().constraints.filterIsInstance<SketchConstraint.VerticalDistance>().single().value)
        assertEquals(listOf("12 mm", "8 mm"), shown().filterNot { it.measured }.map { it.expression }.sorted())
        assertEquals(listOf("Across", "Up"), shown().filterNot { it.measured }.map { it.label }.sorted(), "named by what they hold")
        assertEquals(emptyList(), shown().filter { it.measured }.map { it.expression }, "no side measured besides what holds it")
    }

    @Test
    fun aCentreRectanglesWidthAndHeightTypedCentreItWhereItWasStarted() {
        part.newSketch()
        part.view.sketch.use(SketchTool.CENTRE_RECTANGLE)
        pointer().click(pixel(10.0, 10.0), adding = false)
        pointer().hover(pixel(40.0, 30.0))
        assertEquals(2, liveSizes(part.view.sketch).size, "its width and height shown as the pointer moves")
        type("30, 20")
        assertEquals(true, part.placeTyped())
        val points = solved().geometry.points.filterKeys { it != dittocad.model.document.SketchPointId.ORIGIN }.values
        val xs = points.map { it.x }
        val ys = points.map { it.y }
        assertEquals(-5.0, xs.min(), 1e-6)
        assertEquals(25.0, xs.max(), 1e-6)
        assertEquals(0.0, ys.min(), 1e-6)
        assertEquals(20.0, ys.max(), 1e-6)
        assertEquals("30 mm", definition().constraints.filterIsInstance<SketchConstraint.HorizontalDistance>().single().value)
        assertEquals("20 mm", definition().constraints.filterIsInstance<SketchConstraint.VerticalDistance>().single().value)
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun aRadiusTypedForAnArcHoldsItOnceDrawn() {
        started("A", Vec2(30.0, 10.0))
        type("5")
        part.placeTyped()
        pointer().click(pixel(10.0, 30.0), adding = false)
        val arc = definition().curves.single() as SketchCurve.Arc
        assertEquals(5.0, solved().geometry.radii.getValue(arc.id), 1e-9)
        assertEquals("5 mm", definition().constraints.filterIsInstance<SketchConstraint.Radius>().single().value)
    }

    @Test
    fun whatIsNoLengthIsNotPlacedAndBeforeTheFirstPointNothingIsTyped() {
        part.newSketch()
        workspace.runKeys("L")
        assertFalse(part.typeSize('2'), "nothing is placed yet: the key does what it always does")
        pointer().click(pixel(10.0, 10.0), adding = false)
        type("2x")
        assertFalse(part.placeTyped())
        assertEquals("2x", part.view.sketch.typed, "it waits to be put right")
    }

    @Test
    fun theKeysTypeTheSizeAndEnterPlacesIt() = uiTest {
        started("L", Vec2(50.0, 10.0))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Four) }
        val field = onNode(textOf(hasTestTag(SIZE_EDITOR))).assertIsFocused()
        field.performTextInput("0")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("40 mm", definition().constraints.filterIsInstance<SketchConstraint.Distance>().single().value)
    }
}
