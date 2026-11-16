package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerIcon
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The pointer while sketching (owner reports 194, 252): a crosshair while a sketch is placed and while a tool draws,
 * where the next point snaps shown, the hand over what trim would take, the platform's own with the selection tool.
 */
class SketchPointerTest {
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
    fun placingASketchShowsTheCrosshair() {
        assertEquals(PointerIcon.Default, pointerOf(part))
        workspace.runCommand(SketchCommands.NEW_SKETCH)
        assertEquals(PointerIcon.Crosshair, pointerOf(part))
    }

    @Test
    fun aDrawingToolShowsTheCrosshairAndWhereItsNextPointSnaps() {
        part.newSketch()
        assertEquals(PointerIcon.Default, pointerOf(part), "the selection tool keeps the platform's pointer")
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 0.0), adding = false)
        workspace.runKeys("Escape")
        assertEquals(PointerIcon.Crosshair, pointerOf(part))
        pointer().hover(pixel(40.0, 0.0))
        assertIs<Placed.OnPoint>(part.view.sketch.snap, "on the line's end, the next point lands on it")
        pointer().hover(pixel(20.0, 0.0))
        assertIs<Placed.OnMiddle>(part.view.sketch.snap, "on the line's middle, the next point is held halfway along it")
        pointer().hover(pixel(10.0, 0.0))
        assertIs<Placed.OnCurve>(part.view.sketch.snap, "on the line, the next point is held on it")
        pointer().hover(pixel(20.0, 30.0))
        assertIs<Placed.Free>(part.view.sketch.snap)
    }

    @Test
    fun trimShowsTheHandOverThePieceItWouldTake() {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(0.0, 0.0), adding = false)
        pointer().click(pixel(40.0, 0.0), adding = false)
        workspace.runKeys("Escape")
        workspace.runKeys("T")
        pointer().hover(pixel(20.0, 30.0))
        assertEquals(PointerIcon.Crosshair, pointerOf(part))
        pointer().hover(pixel(20.0, 0.0))
        assertEquals(PointerIcon.Hand, pointerOf(part))
    }
}
