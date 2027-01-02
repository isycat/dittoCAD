package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.DocumentFormat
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
import kotlin.test.assertTrue

/** A fillet's radius, or a chamfer's distance, typed straight after the corner is clicked. */
class CornerSizeTypedTest {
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

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun said() = part.view.refused?.said?.texts.orEmpty().joinToString("")

    /** Types [text] as the keys type it, and Enter. */
    private fun type(text: String) {
        text.forEach { assertTrue(part.typeSize(it), "'$it' types") }
        assertTrue(part.placeTyped(), "'$text' is taken")
    }

    /** A 30 by 20 rectangle from the origin, its top right corner at (30, 20). */
    private fun rectangle() {
        part.newSketch()
        workspace.runKeys("R")
        click(0.0, 0.0)
        click(30.0, 20.0)
    }

    @Test
    fun aFilletsRadiusIsTypedStraightAfterItsCorner() {
        rectangle()
        part.view.sketch.use(SketchTool.FILLET)
        click(30.0, 20.0)
        type("5")
        val arc = definition().curves.filterIsInstance<SketchCurve.Arc>().single()
        assertEquals("5 mm", definition().constraints.filterIsInstance<SketchConstraint.Radius>().single { it.curve == arc.id }.value)
        assertEquals(5.0, solved().geometry.radii.getValue(arc.id), 1e-9)
        assertEquals(emptySet(), solved().conflicting)
        assertFalse(part.typeSize('7'), "typed once, the size waits no more")
    }

    @Test
    fun aFilletKeepsOneTouchAtEachEndThroughResizeUndoAndSave() {
        rectangle()
        part.view.sketch.use(SketchTool.FILLET)
        click(30.0, 20.0)
        type("4")
        val arc = definition().curves.filterIsInstance<SketchCurve.Arc>().single()
        val touches = definition().constraints.filterIsInstance<SketchConstraint.Tangent>()
        assertEquals(2, touches.size)
        assertEquals(setOf(arc.start, arc.end), touches.mapNotNull { it.at }.toSet())
        touches.forEach {
            assertEquals(arc.id, it.curve)
            assertTrue(checkNotNull(it.at) in definition().curvesById.getValue(it.line).points)
        }
        val marks = constraintMarks(definition(), solved()).filter { it.kind == ConstraintKind.TANGENT }
        assertEquals(touches.map { solved().geometry.points.getValue(checkNotNull(it.at)) }, marks.map { it.at })
        part.undo()
        part.redo()
        val read = Session(DocumentFormat.decode(DocumentFormat.encode(part.document)), "reopened")
        val reopened = (read.part.feature(sketch).definition as SketchFeature).sketch
        assertEquals(touches, reopened.constraints.filterIsInstance<SketchConstraint.Tangent>())
        assertEquals(emptySet(), read.evaluation.sketches.getValue(sketch).conflicting)
    }

    @Test
    fun aChamfersDistanceIsTypedStraightAfterItsCorner() {
        rectangle()
        part.view.sketch.use(SketchTool.CHAMFER)
        click(30.0, 20.0)
        type("4")
        assertTrue(definition().constraints.none { it is SketchConstraint.Tangent })
        assertEquals("4 mm", definition().constraints.filterIsInstance<SketchConstraint.Distance>().last().value)
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun aClickOffACornerSaysWhyAndAnotherClickEndsTheTyping() {
        rectangle()
        part.view.sketch.use(SketchTool.FILLET)
        click(15.0, 10.0)
        assertTrue(said().startsWith("A fillet rounds a corner"), said())
        click(30.0, 20.0)
        assertNull(part.view.refused, "a corner clicked is rounded")
        click(15.0, 10.0)
        assertFalse(part.typeSize('5'), "a size waits for typing only until the next click")
    }
}
