package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A selected sketch is drawn on the model on its plane, whatever made from it and however it is shown, and only while it
 * is selected (owner, 2026-11-16).
 */
class SelectedSketchesTest {
    private val part = Session(Part(), "plate")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    /** A 30 by 20 rectangle, drawn and closed. */
    private fun rectangle() {
        part.newSketch()
        workspace.runKeys("R")
        val pointer = SketchPointer(part, sketch, camera, size, reach = 8f)
        pointer.click(pixel(0.0, 0.0), adding = false)
        pointer.click(pixel(30.0, 20.0), adding = false)
        workspace.runKeys("Escape")
        part.view.sketch.open(null)
    }

    private fun drawnCorners(): Set<Pair<Int, Int>> = selectedSketchCurves(part)
        .flatMap { onScreen(it, camera, size.first, size.second) }
        .map { it.x.toInt() to it.y.toInt() }.toSet()

    @Test
    fun aSelectedSketchIsDrawnOnItsPlaneAndGoneOnceDeselected() {
        rectangle()
        part.view.select(Selection.Empty)
        assertTrue(selectedSketchCurves(part).isEmpty(), "not selected, not drawn")
        part.view.select(Selection.Feature(sketch))
        assertEquals(4, selectedSketchCurves(part).size)
        val corners = listOf(pixel(0.0, 0.0), pixel(30.0, 20.0)).map { it.x.toInt() to it.y.toInt() }
        assertTrue(drawnCorners().containsAll(corners), "drawn where its corners are on the model: ${drawnCorners()}")
        assertEquals(1, selectedSketchProfiles(part).size, "and its profile filled (report 494)")
        part.view.select(Selection.Empty)
        assertTrue(selectedSketchCurves(part).isEmpty(), "deselected, gone")
        assertTrue(selectedSketchProfiles(part).isEmpty(), "its profile too")
    }

    @Test
    fun aSketchAVolumeIsMadeFromIsStillDrawnWhileSelected() {
        rectangle()
        part.view.select(Selection.Feature(sketch))
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        part.view.select(Selection.Feature(sketch))
        assertEquals(4, selectedSketchCurves(part).size)
    }

    @Test
    fun anOpenSketchDrawsItselfAndIsNotDrawnTwice() {
        rectangle()
        part.openSketch(sketch)
        part.view.select(Selection.Feature(sketch))
        assertTrue(selectedSketchCurves(part).isEmpty())
    }
}
