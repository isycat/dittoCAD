package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Dragging in an open sketch, through the viewport as the mouse does it: the drawing changes, the view never does. */
@OptIn(ExperimentalTestApi::class)
class SketchDragTest {
    private val part = Session(Part(), "bracket")
    private val sketch = FeatureId("F1")

    private fun opened() {
        part.newSketch()
        part.view.turning = null
        part.view.camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(20.0, 0.0)) }
    }

    private fun radius() = part.evaluation.sketches.getValue(sketch).geometry.radii.values.single()

    @Test
    fun aDragOnACirclesEdgeChangesItsRadiusAndNeverTheView() = runComposeUiTest {
        opened()
        setContent { App(Workspace(part)) }
        waitForIdle()
        val before = part.view.camera
        onNodeWithContentDescription("model view").performMouseInput {
            val rim = part.view.camera.project(Vec3(20.0, 0.0, 0.0), width, height)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
            moveTo(rim)
            press()
            moveTo(rim + Offset(15f, 0f))
            moveTo(rim + Offset(40f, 0f))
            release()
        }
        waitForIdle()
        assertEquals(before, part.view.camera, "the left button never moves the view in a sketch")
        assertTrue(radius() > 20.5, "the drag on the edge made the circle larger: ${radius()}")
        part.undo()
        assertTrue(kotlin.math.abs(radius() - 20.0) < 1e-6, "and the whole drag is one step of undo: ${radius()}")
    }

    @Test
    fun aDragOnACurveThatCannotMoveLeavesTheViewWhereItIs() = runComposeUiTest {
        opened()
        val circle = sketchOf(part, sketch)!!.curves.single()
        part.editSketch(sketch) { it.constrained(SketchConstraint.Radius(circle.id, "20 mm")) }
        setContent { App(Workspace(part)) }
        waitForIdle()
        val before = part.view.camera
        onNodeWithContentDescription("model view").performMouseInput {
            val rim = part.view.camera.project(Vec3(20.0, 0.0, 0.0), width, height)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
            moveTo(rim)
            press()
            moveTo(rim + Offset(0f, 30f))
            moveTo(rim + Offset(0f, 60f))
            release()
        }
        waitForIdle()
        assertEquals(before, part.view.camera, "a held radius does not hand the drag to the view")
    }
}
