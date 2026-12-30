package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bar on a picked edge, used with the mouse in a real viewport: dragging it moves the edge as one edit to undo, a
 * press on it without a drag leaves the sketch as it is.
 */
@OptIn(ExperimentalTestApi::class)
class SketchHandleOnViewTest {
    private val camera = Camera(Vec3.ZERO, VIEW_DISTANCE, -PI / 2, PI / 2)

    /** A free level line from (-40, 0) to (0, 0), picked, in a viewport [SIDE] wide and tall. */
    private fun ComposeUiTest.opened(): Pair<Session, FeatureId> {
        val (s1, a) = SketchDefinition().addingPoint(-LINE, 0.0)
        val (s2, b) = s1.addingPoint(0.0, 0.0)
        val (s3, line) = s2.addingCurve { SketchCurve.Line(it, a, b) }
        val (part, sketchId) = Part().adding("sketch", SketchFeature(s3))
        val session = Session(part, "sketch")
        session.view.camera = camera
        session.view.sketch.open(sketchId)
        session.view.sketch.pick(SketchItem.Curve(line), adding = false)
        setContent {
            DittoTheme { Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(SIDE.dp)) }
        }
        settle()
        return session to sketchId
    }

    private fun ComposeUiTest.settle() {
        repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
        waitForIdle()
    }

    private fun places(session: Session, id: FeatureId): List<Vec2> {
        val solved = session.evaluation.sketches.getValue(id)
        val sketch = (session.part.feature(id).definition as SketchFeature).sketch
        return sketch.curves.single().points.map { solved.geometry.points.getValue(it) }
    }

    private fun pixel(x: Double, y: Double): Offset =
        camera.project(Vec3(x, y, 0.0), SIDE, SIDE)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    @Test
    fun draggingTheBarMovesTheEdgeAsOneEdit() = uiTest {
        val (session, id) = opened()
        val bar = pixel(-LINE / 2, 0.0)
        val to = pixel(-LINE / 2, UP)
        onRoot().performMouseInput {
            moveTo(bar)
            press()
            (1..STEPS).forEach { moveTo(bar + (to - bar) * (it.toFloat() / STEPS)) }
            release()
        }
        settle()
        val moved = places(session, id)
        moved.forEach { assertEquals(UP, it.y, MM, "both ends went up with the bar: $moved") }
        assertEquals(-LINE, moved[0].x, MM, "and stayed where they were along it: $moved")
        session.undo()
        settle()
        places(session, id).forEach { assertEquals(0.0, it.y, MM, "one undo puts the edge back: ${places(session, id)}") }
    }

    @Test
    fun draggingTheFourArrowsMovesAllThatIsPicked() = uiTest {
        val (s1, a) = SketchDefinition().addingPoint(-LINE, 0.0)
        val (s2, b) = s1.addingPoint(0.0, 0.0)
        val (s3, low) = s2.addingCurve { SketchCurve.Line(it, a, b) }
        val (s4, c) = s3.addingPoint(-LINE, LINE / 2)
        val (s5, d) = s4.addingPoint(0.0, LINE / 2)
        val (s6, high) = s5.addingCurve { SketchCurve.Line(it, c, d) }
        val (part, id) = Part().adding("sketch", SketchFeature(s6))
        val session = Session(part, "sketch")
        session.view.camera = camera
        session.view.sketch.open(id)
        session.view.sketch.pick(SketchItem.Curve(low), adding = false)
        session.view.sketch.pick(SketchItem.Curve(high), adding = true)
        setContent {
            DittoTheme { Viewport(session, menu = {}, opens = { _, _ -> }, modifier = Modifier.size(SIDE.dp)) }
        }
        settle()
        // The middle of both lines' bounds, where neither of them lies.
        val arrows = pixel(-LINE / 2, LINE / 4)
        val to = pixel(-LINE / 2, LINE / 4 + UP)
        onRoot().performMouseInput {
            moveTo(arrows)
            press()
            (1..STEPS).forEach { moveTo(arrows + (to - arrows) * (it.toFloat() / STEPS)) }
            release()
        }
        settle()
        val solved = session.evaluation.sketches.getValue(id)
        val heights = listOf(a, b, c, d).map { solved.geometry.points.getValue(it).y }
        assertEquals(listOf(UP, UP, LINE / 2 + UP, LINE / 2 + UP), heights.map { Math.round(it * 2) / 2.0 }, "both lines went up: $heights")
    }

    @Test
    fun aPressOnTheBarWithoutADragMovesNothing() = uiTest {
        val (session, id) = opened()
        val before = places(session, id)
        onRoot().performMouseInput {
            moveTo(pixel(-LINE / 2, 0.0))
            press()
            release()
        }
        settle()
        assertEquals(before, places(session, id), "a click leaves the sketch as it is")
        assertTrue(session.view.sketch.picked.isNotEmpty(), "the edge under the click is still picked")
    }

    private companion object {
        const val SIDE = 400
        const val VIEW_DISTANCE = 120.0
        const val LINE = 40.0
        const val UP = 10.0
        const val MM = 0.5
        const val STEPS = 8
        const val SETTLE_FRAMES = 3
    }
}
