package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every sketch element shows its size: live while it is drawn, measured until it has a dimension, which a click makes. */
@OptIn(ExperimentalTestApi::class)
class SketchSizesTest {
    private val part = Session(Document(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.document.feature(sketch).definition as FeatureDefinition.Sketch).sketch

    private fun shown() = sketchSizesShown(definition(), part.evaluation.sketches.getValue(sketch), emptyMap()).map { it.shown }

    @Test
    fun aCircleShowsItsRadiusLiveWhileItIsDrawn() {
        part.newSketch()
        workspace.runKeys("C")
        pointer().click(pixel(10.0, 10.0), adding = false)
        pointer().hover(pixel(22.0, 15.0))
        assertEquals(listOf("R 13 mm"), liveSizes(part.view.sketch).map { it.text })
    }

    @Test
    fun aRectangleShowsItsWidthAndHeightLiveAndOnceEachWhenDrawn() {
        part.newSketch()
        workspace.runKeys("R")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().hover(pixel(30.0, 20.0))
        assertEquals(listOf("30 mm", "20 mm"), liveSizes(part.view.sketch).map { it.text })
        pointer().click(pixel(30.0, 20.0), adding = false)
        assertEquals(listOf("30 mm", "20 mm"), shown().map { it.annotation.text }, "one of each pair of equal sides")
        assertTrue(shown().all { it.measured })
    }

    @Test
    fun aLineWithNoDimensionShowsWhatItMeasuresAndAClickMakesThatADimension() = runComposeUiTest {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 30.0), adding = false)
        workspace.runKeys("Escape")
        val length = shown().single()
        assertEquals("50 mm", length.annotation.text)
        setContent { App(workspace) }
        onNodeWithTag("$DRIVEN_SIZE:${length.label}").performClick()
        onNodeWithTag(SIZE_EDITOR).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val dimension = definition().constraints.filterIsInstance<SketchConstraint.Distance>().single()
        assertEquals("50 mm", dimension.value)
        assertTrue(shown().none { it.measured }, "now a dimension, it is no longer measured")
        assertEquals(Vec2(40.0, 30.0).length, 50.0)
    }
}
