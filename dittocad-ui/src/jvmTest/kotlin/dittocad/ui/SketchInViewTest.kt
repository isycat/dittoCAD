package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sketch's tools used in the window as a hand uses them: the bar's buttons, clicks and drags in the model view. */
@OptIn(ExperimentalTestApi::class)
class SketchInViewTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val mode get() = part.view.sketch

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    private fun ComposeUiTest.pixel(x: Double, y: Double): Offset {
        val size = view().fetchSemanticsNode().size
        val at = assertNotNull(part.view.camera.project(Vec3(x, y, 0.0), size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun ComposeUiTest.clickAt(x: Double, y: Double, button: MouseButton = MouseButton.Primary) {
        val at = pixel(x, y)
        view().performMouseInput { moveTo(at) }
        waitForIdle()
        view().performMouseInput { click(at, button) }
        waitForIdle()
    }

    private fun ComposeUiTest.button(title: String) {
        // The bar scrolls along where it is wider than the window, its ends under the arrows that say so: pressed as the
        // button itself, wherever the bar is scrolled.
        onNodeWithContentDescription(title, substring = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
    }

    private fun circles() {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(0.0, 0.0)), Vec2(10.0, 0.0)) }
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(30.0, 0.0)), Vec2(36.0, 0.0)) }
    }

    @Test
    fun twoCirclesAreMadeTouchingInTheViewAndARightClickEndsTheTool() = uiTest {
        circles()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        button("Touching")
        assertEquals(ConstraintKind.TANGENT, mode.arming)
        clickAt(0.0, 10.0)
        // On the circle's rim, where its measured radius is drawn: the waiting tool takes the circle, not the size.
        clickAt(30.0, 6.0)
        assertTrue(definition().constraints.single() is SketchConstraint.RoundsTouching, "${definition().constraints}")
        assertEquals(ConstraintKind.TANGENT, mode.arming, "it waits for the next")
        clickAt(-50.0, -50.0, MouseButton.Secondary)
        assertNull(mode.arming, "a right click ends it")
    }

    @Test
    fun aClickOnNothingEndsAWaitingConstraintInTheView() = uiTest {
        circles()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        button("On the curve")
        clickAt(-50.0, -50.0)
        assertNull(mode.arming, "a click on nothing ends it")
    }

    @Test
    fun theOffsetButtonThenAClickOnACircleDrawsItAgainAlongside() = uiTest {
        circles()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        button("Offset")
        assertEquals(SketchTool.OFFSET, mode.tool)
        clickAt(0.0, 10.0)
        assertTrue(definition().constraints.any { it is SketchConstraint.Offset }, "offset made: ${definition().constraints}")
        // The copy follows the pointer out to 30 from the centre, and the next click places it there.
        view().performMouseInput { moveTo(pixel(0.0, 30.0)) }
        waitForIdle()
        val copy = (definition().constraints.single { it is SketchConstraint.Offset } as SketchConstraint.Offset).curve
        val radius = assertNotNull(part.evaluation.sketches[sketch]?.geometry?.radii?.get(copy))
        assertTrue(kotlin.math.abs(radius - 30.0) < 0.5, "the copy followed the pointer: radius $radius")
        clickAt(0.0, 30.0)
        assertNull(mode.offsetting, "the click placed it")
    }

    @Test
    fun aDoubleClickOnNothingFinishesTheSketch() = uiTest {
        circles()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val at = pixel(-60.0, -60.0)
        view().performMouseInput { moveTo(at) }
        waitForIdle()
        view().performMouseInput { doubleClick(at) }
        waitForIdle()
        assertNull(mode.feature, "the sketch is finished (report 495)")
    }
}
