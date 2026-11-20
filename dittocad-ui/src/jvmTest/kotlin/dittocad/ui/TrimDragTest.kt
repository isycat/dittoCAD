package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A drag with the trim tool trims every piece of a curve it crosses, and all it trimmed is one undo. */
class TrimDragTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun click(x: Double, y: Double) = pointer().click(pixel(x, y), adding = false)

    private fun lines() = (part.part.feature(sketch).definition as SketchFeature).sketch.curves.filterIsInstance<SketchCurve.Line>()

    private fun length(line: SketchCurve.Line): Double = part.evaluation.sketches.getValue(sketch).geometry.points.let {
        it.getValue(line.start).distanceTo(it.getValue(line.end))
    }

    private fun said() = part.view.refused?.said?.texts.orEmpty().joinToString("")

    /** Three level lines, 40 long, crossed at their middles by one upright line. */
    private fun ladder() {
        part.newSketch()
        listOf(0.0, 10.0, 20.0).forEach { y ->
            workspace.runKeys("L")
            click(0.0, y)
            click(40.0, y)
            workspace.runKeys("Escape")
            workspace.runKeys("Escape")
        }
        workspace.runKeys("L")
        click(20.0, -10.0)
        click(20.0, 30.0)
        workspace.runKeys("Escape")
        workspace.runKeys("Escape")
        assertEquals(4, lines().size)
    }

    private fun sweep(vararg through: Pair<Double, Double>) {
        val pointer = pointer()
        assertTrue(pointer.grab(pixel(through.first().first, through.first().second)), "the trim tool takes the drag")
        through.drop(1).forEach { (x, y) -> pointer.dragTo(pixel(x, y)) }
        pointer.drop()
    }

    @Test
    fun aDragAcrossThreeLinesTrimsEachAndOneUndoBringsThemAllBack() {
        ladder()
        workspace.runKeys("T")
        assertEquals(SketchTool.TRIM, part.view.sketch.tool)
        // Up across the right halves, in two moves of the pointer.
        sweep(30.0 to -5.0, 30.0 to 12.0, 30.0 to 25.0)
        assertEquals(3, lines().count { abs(length(it) - 20.0) < 1e-6 }, "each crossed line trimmed back to the upright one")
        assertEquals(4, lines().size, "nothing else taken")
        part.undo()
        assertEquals(4, lines().size)
        assertTrue(lines().all { abs(length(it) - 40.0) < 1e-6 }, "one undo brings back all three")
    }

    @Test
    fun aDragAcrossNoCurveAndAClickOnNoneSayWhy() {
        ladder()
        workspace.runKeys("T")
        sweep(30.0 to 4.5, 36.0 to 5.5)
        assertEquals("Nothing trimmed: drag across the curves to trim", part.view.announced?.name)
        click(35.0, 5.0)
        assertTrue(said().startsWith("Trim takes away"), said())
        click(30.0, 10.0)
        assertNull(part.view.refused, "a curve clicked is trimmed")
        assertEquals(1, lines().count { abs(length(it) - 20.0) < 1e-6 })
    }
}
