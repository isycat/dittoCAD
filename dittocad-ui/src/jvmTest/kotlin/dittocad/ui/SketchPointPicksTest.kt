package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.sketchesRead
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * CON-03 and CON-08 (Model: links, one link mechanism): a point of a selected sketch is picked on the model, out of the
 * sketch, as a vertex is; a construction way placing from it ties what it makes to the sketch's point, so it follows the
 * point as the sketch is redrawn.
 */
@OptIn(ExperimentalTestApi::class)
class SketchPointPicksTest {
    private val drawn = SketchDefinition().addingPoint(5.0, 0.0).let { (one, a) ->
        one.addingPoint(35.0, 0.0).let { (two, b) -> Triple(two.addingCurve { SketchCurve.Line(it, a, b) }.first, a, b) }
    }
    private val start = drawn.second
    private val end = drawn.third
    private val session = Session(Part().adding("sketch", SketchFeature(drawn.first)).first, "plate")
    private val sketch: FeatureId = session.part.features.single().id
    private val workspace by lazy { Workspace(session) }

    init {
        session.view.camera = Camera(Vec3(20.0, 0.0, 0.0), 120.0, -PI / 2, PI / 2)
    }

    private fun ComposeUiTest.pixel(x: Double, y: Double): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, 0.0), size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun pixelOf(x: Double, y: Double): Offset {
        val at = assertNotNull(session.view.camera.project(Vec3(x, y, 0.0), SIZE.first, SIZE.second)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    private fun under(x: Double, y: Double, nudge: Float = 0f) =
        selectedSketchPointUnder(session, session.view.camera, SIZE, pixelOf(x, y) + Offset(nudge, nudge), REACH)

    @Test
    fun aPointOfASelectedSketchIsFoundUnderThePointerAndCtrlAddsAnother() {
        assertEquals(null, under(5.0, 0.0), "none while the sketch is not selected")
        session.view.select(Selection.Feature(sketch))
        assertEquals(SketchPointAt(sketch, start), under(5.0, 0.0, nudge = 3f), "the point within reach of the pointer")
        assertEquals(null, under(20.0, 0.0), "none along the line away from its points")
        session.pickSketchPoint(SketchPointAt(sketch, start), adding = false)
        assertEquals(Selection.SketchedPoints(sketch, listOf(start)), session.view.selection, "a click on it picks the point")
        assertEquals(SketchPointAt(sketch, end), under(35.0, 0.0), "the sketch stays drawn and pickable while its points are")
        session.pickSketchPoint(SketchPointAt(sketch, end), adding = true)
        assertEquals(Selection.SketchedPoints(sketch, listOf(start, end)), session.view.selection, "Ctrl adds the other")
        session.pickSketchPoint(SketchPointAt(sketch, start), adding = true)
        session.pickSketchPoint(SketchPointAt(sketch, end), adding = true)
        assertEquals(Selection.Feature(sketch), session.view.selection, "the last taken out leaves the sketch selected")
    }

    @Test
    fun aClickOnAPointOfASelectedSketchPicksItAndCtrlAddsAnother() = uiTest {
        Workspace(session, modelDrawing = testModelDrawing()).let { made -> setContent { DittoScreen(made) } }
        session.view.select(Selection.Feature(sketch))
        waitForIdle()
        val model = onNodeWithContentDescription("model view")
        model.performMouseInput { moveTo(pixel(5.0, 0.0)) }
        waitForIdle()
        assertEquals(SketchPointAt(sketch, start), session.view.sketchPointHovered, "the point under the pointer is lit first")
        model.performMouseInput { click(pixel(5.0, 0.0)) }
        waitForIdle()
        assertEquals(Selection.SketchedPoints(sketch, listOf(start)), session.view.selection, "a click on it picks the point")
        mainClock.advanceTimeBy(DOUBLE_CLICK_WAIT)
        model.performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click(pixel(35.0, 0.0)) }
            key { keyUp(Key.CtrlLeft) }
        }
        waitForIdle()
        assertEquals(Selection.SketchedPoints(sketch, listOf(start, end)), session.view.selection, "Ctrl adds the other")
    }

    @Test
    fun aLineThroughTwoSketchPointsIsTiedToThemAndFollowsTheSketch() {
        session.view.select(Selection.SketchedPoints(sketch, listOf(start, end)))
        assertTrue(workspace.runCommand(HoldTools.LINE_FROM_POINTS), "a line through two points is offered")
        val line = session.part.features.last().id
        val tied = session.document.snapLinks.filter { it.handle.of == HandleOwner.Feature(line) }
        assertTrue(tied.isNotEmpty() && tied.all { link -> link.to.sketchesRead == setOf(sketch) }, "tied to the sketch's points: $tied")
        val redrawn = drawn.first.copy(points = drawn.first.points.map { if (it.id == end) SketchPoint(end, 5.0, 30.0) else it })
        session.change(session.part.updating(sketch) { it.copy(definition = SketchFeature(redrawn)) })
        assertEquals(emptyList(), session.evaluation.problems)
        val way = (session.evaluation.datums[line] as DatumGeometry.Line).direction.normalized()
        assertTrue(abs(abs(way dot Vec3.Y) - 1) <= NEAR, "it turned with the redrawn point: $way")
    }

    private companion object {
        const val NEAR = 1e-6
        val SIZE = 800 to 600
        const val REACH = 8f

        // Well past the double click's wait, so the next click is one of its own.
        const val DOUBLE_CLICK_WAIT = 2_000L
    }
}
