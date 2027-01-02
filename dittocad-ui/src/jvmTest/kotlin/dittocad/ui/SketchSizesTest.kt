package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ShownAt
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every sketch element shows its size: live while it is drawn, measured until it has a dimension, which a click makes. */
@OptIn(ExperimentalTestApi::class)
class SketchSizesTest {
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

    private fun shown() = sketchSizesShown(definition(), part.evaluation.sketches.getValue(sketch), emptyMap()).map { it.shown }

    /**
     * Every drawing tool, taken and with the pointer over the sketch before any point is placed, then after each of its
     * first points, sizes what it would draw without failing: Slot read its first point before one was placed, and the
     * failure stopped the window (2026-11-19).
     */
    @Test
    fun everyToolSizesWhatItWouldDrawFromItsFirstPointerMoveOn() {
        part.newSketch()
        SketchTool.entries.forEach { tool ->
            part.view.sketch.use(tool)
            pointer().hover(pixel(5.0, 5.0))
            liveSizes(part.view.sketch)
            listOf(pixel(0.0, 0.0), pixel(30.0, 0.0)).forEach { at ->
                pointer().click(at, adding = false)
                pointer().hover(pixel(15.0, 12.0))
                liveSizes(part.view.sketch)
            }
            part.view.sketch.use(SketchTool.SELECT)
        }
    }

    @Test
    fun aCircleShowsItsRadiusLiveWhileItIsDrawn() {
        part.newSketch()
        workspace.runKeys("C")
        pointer().click(pixel(10.0, 10.0), adding = false)
        pointer().hover(pixel(22.0, 15.0))
        assertEquals(listOf("R 13"), liveSizes(part.view.sketch).map { it.text })
    }

    @Test
    fun aRectangleShowsItsWidthAndHeightLiveAndOnceEachWhenDrawn() {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().hover(pixel(30.0, 20.0))
        assertEquals(listOf("30", "20"), liveSizes(part.view.sketch).map { it.text })
        pointer().click(pixel(30.0, 20.0), adding = false)
        assertEquals(listOf("30", "20"), shown().map { it.annotation.text }, "one of each pair of equal sides")
        assertTrue(shown().all { it.measured })
    }

    @Test
    fun unlockingOneSideKeepsTheMeasurementInPlaceAndUndoRestoresTheDimension() = uiTest {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
        val line = definition().curves.first() as SketchCurve.Line
        val at = ShownAt(0.0, -6.0)
        val dimension = SketchConstraint.Distance(line.start, line.end, "30 mm", at)
        part.editSketch(sketch) { it.constrained(dimension) }
        setContent { DittoScreen(workspace) }
        onNodeWithTag(SIZE_LOCK).performClick()
        waitForIdle()
        assertEquals(null, part.view.editingSize)
        val offer = part.view.unlockOffer as Unlocking.OfDimension
        assertEquals(dimension, offer.constraint)
        part.unlock(offer)
        waitForIdle()
        onNodeWithTag(SIZE_LOCK).assertDoesNotExist()
        assertTrue(shown().all { it.measured })
        assertEquals(at, definition().measuredAt.single().to)
        part.undo()
        waitForIdle()
        onNodeWithTag(SIZE_LOCK).assertExists()
        assertEquals(dimension, definition().constraints.last())
    }

    @Test
    fun aLineWithNoDimensionShowsWhatItMeasuresAndAClickMakesThatADimension() = uiTest {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        val length = shown().single()
        assertEquals("50", length.annotation.text)
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$DRIVEN_SIZE:${length.key}").performClick()
        onNodeWithTag(SIZE_EDITOR).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val dimension = definition().constraints.filterIsInstance<SketchConstraint.Distance>().single()
        assertEquals("50 mm", dimension.value)
        assertTrue(shown().none { it.measured }, "now a dimension, it is no longer measured")
        assertEquals(Vec2(40.0, 30.0).length, 50.0)
    }

    @Test
    fun aMeasuredSizeOpensAtAMouseClickOnItsText() = uiTest {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        val length = shown().single()
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$DRIVEN_SIZE:${length.key}").performMouseInput { click(center) }
        waitForIdle()
        onNodeWithTag(SIZE_EDITOR).assertExists("a real click, not only a click through the semantics, opens it")
    }

    @Test
    fun eachOfARectanglesMeasuredSizesOpensAtAMouseClickAndBecomesItsOwnDimension() = uiTest {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(30.0, 20.0), adding = false)
        val (width, height) = shown()
        assertEquals(listOf("30", "20"), listOf(width, height).map { it.annotation.text })
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$DRIVEN_SIZE:${height.key}").performMouseInput { click(center) }
        waitForIdle()
        onAllNodes(hasTestTag(SIZE_EDITOR)).assertCountEquals(1)
        onNodeWithTag(SIZE_EDITOR).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("20 mm"), definition().constraints.filterIsInstance<SketchConstraint.Distance>().map { it.value })
        assertEquals(listOf("30"), shown().filter { it.measured }.map { it.annotation.text }, "the width is still measured")
        onNodeWithTag("$DRIVEN_SIZE:${width.key}").performMouseInput { click(center) }
        waitForIdle()
        onAllNodes(hasTestTag(SIZE_EDITOR)).assertCountEquals(1)
    }

    @Test
    fun sizesMeasuredOfTheSameKindOfCurveHaveKeysOfTheirOwn() {
        part.newSketch()
        workspace.runKeys("C")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(10.0, 0.0), adding = false)
        workspace.runKeys("C")
        pointer().click(pixel(40.0, 0.0), adding = false)
        pointer().click(pixel(45.0, 0.0), adding = false)
        assertEquals(listOf("R 10", "R 5"), shown().map { it.annotation.text })
        assertEquals(2, shown().map { it.key }.distinct().size)
    }

    /** A line 50 mm long with its length a dimension, the sketch open. */
    private fun dimensionedLine() {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        val line = definition().curves.single() as SketchCurve.Line
        part.editSketch(sketch) { it.constrained(SketchConstraint.Distance(line.start, line.end, "50 mm")) }
    }

    @Test
    fun aDimensionsRightButtonPicksItAndItsMenuDeletesIt() = uiTest {
        dimensionedLine()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:Size 1").performMouseInput { click(center, MouseButton.Secondary) }
        waitForIdle()
        assertEquals(listOf<SketchItem>(SketchItem.Constraint(0)), part.view.sketch.picked, "the right button picks the dimension")
        // The menu's Delete, opened over the panels; the inspector's own is tagged as its button.
        onAllNodes(hasText("Delete") and !inInspector()).assertCountEquals(1).onLast().performClick()
        waitForIdle()
        assertTrue(definition().constraints.none { it is SketchConstraint.Distance }, "the menu's Delete takes it out")
    }

    @Test
    fun aDimensionClickedIsPickedAndDeleteTakesItOutWithItsValueOpen() = uiTest {
        dimensionedLine()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:Size 1").performClick()
        waitForIdle()
        assertEquals(listOf<SketchItem>(SketchItem.Constraint(0)), part.view.sketch.picked, "a click picks it as its value opens")
        onNodeWithTag(SIZE_EDITOR).performKeyInput { pressKey(Key.Delete) }
        waitForIdle()
        assertTrue(definition().constraints.none { it is SketchConstraint.Distance }, "Delete takes it out")
        onAllNodes(hasTestTag(SIZE_EDITOR)).assertCountEquals(0)
    }

    @Test
    fun aMeasuredSizeIsDraggedByItsTextAndStaysThereAndAsADimension() {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        val solved = part.evaluation.sketches.getValue(sketch)
        val measured = sketchSizesShown(definition(), solved, emptyMap()).single()
        val dragged = measured.dragged(part, sketch, solved.frame)
        val move = checkNotNull(dragged.move) { "a measured size drags by its text" }
        move.start()
        move.to(pixel(30.0, 5.0), camera, size)
        move.end()
        val at = definition().measuredAt.single()
        assertEquals(ShownAt(10.0, -10.0), at.to.let { ShownAt(kotlin.math.round(it.x), kotlin.math.round(it.y)) })
        val shown = shown().single().annotation as Annotation.Span
        assertEquals(Vec3(30.0, 5.0, 0.0), shown.label?.let { Vec3(kotlin.math.round(it.x), kotlin.math.round(it.y), it.z) })
        // Set, it is a dimension shown where the measured size was.
        sketchSizesShown(definition(), part.evaluation.sketches.getValue(sketch), emptyMap()).single().let { size ->
            part.editSketch(sketch) { size.set(it, "50 mm") }
        }
        assertEquals(at.to, definition().constraints.filterIsInstance<SketchConstraint.Distance>().single().shownAt)
        assertTrue(definition().measuredAt.isEmpty())
    }
}
