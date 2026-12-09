package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Report 532. In an open sketch, two points picked offer a line between them and three a circle through
 * them, drawn through those points so it moves with them, and nothing else picked with them does.
 */
@OptIn(ExperimentalTestApi::class)
class SketchPointDrawingTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    /** A new sketch with a point at each of [at], picked in that order. */
    private fun picking(vararg at: Vec2) {
        part.newSketch()
        part.editSketch(sketch) { start -> at.fold(start) { drawn, point -> drawn.addingPoint(point.x, point.y).first } }
        definition().points.forEach { part.view.sketch.pick(SketchItem.Point(it.id), adding = true) }
    }

    private fun offered(drawing: PointDrawing) =
        workspace.commands.single { it.id == SketchCommands.pointDrawingCommand(drawing) }.available(workspace)

    @Test
    fun twoPointsPickedOfferALineBetweenThem() {
        picking(Vec2(0.0, 0.0), Vec2(30.0, 10.0))
        assertTrue(offered(PointDrawing.LINE))
        assertFalse(offered(PointDrawing.CIRCLE), "two points have no circle through them alone")
        val ends = definition().points.map { it.id }.toSet()
        assertTrue(workspace.runCommand(SketchCommands.pointDrawingCommand(PointDrawing.LINE)))
        val line = definition().curves.single() as SketchCurve.Line
        assertEquals(ends, setOf(line.start, line.end), "drawn through the points picked, not copies of them")
        assertTrue(part.view.sketch.picked.isEmpty())
        definition().points.forEach { part.view.sketch.pick(SketchItem.Point(it.id), adding = true) }
        assertFalse(offered(PointDrawing.LINE), "a line already joins them")
    }

    @Test
    fun threePointsPickedOfferACircleThroughThem() {
        picking(Vec2(10.0, 0.0), Vec2(30.0, 0.0), Vec2(10.0, 20.0))
        assertFalse(offered(PointDrawing.LINE), "a line takes two points, not three")
        assertTrue(workspace.runCommand(SketchCommands.pointDrawingCommand(PointDrawing.CIRCLE)))
        val circle = definition().curves.single() as SketchCurve.Circle
        val solved = part.evaluation.sketches.getValue(sketch).geometry
        val centre = solved.points.getValue(circle.centre)
        assertTrue(abs(centre.x - 20.0) < 1e-6 && abs(centre.y - 10.0) < 1e-6, "centre $centre")
        assertTrue(solved.radii.getValue(circle.id) > 0.0)
    }

    @Test
    fun threePointsInOneLineOfferNoCircle() {
        picking(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(20.0, 0.0))
        assertFalse(offered(PointDrawing.CIRCLE))
    }

    @Test
    fun theSketchBarShowsTheLineOnlyWhileTwoPointsArePicked() {
        picking(Vec2(0.0, 0.0), Vec2(30.0, 10.0))
        uiTest {
            setContent { DittoScreen(workspace) }
            waitForIdle()
            assertEquals(1, onAllNodes(hasContentDescription(PointDrawing.LINE.title, substring = true)).fetchSemanticsNodes().size)
            part.view.sketch.pick(null, adding = false)
            waitForIdle()
            assertEquals(0, onAllNodes(hasContentDescription(PointDrawing.LINE.title, substring = true)).fetchSemanticsNodes().size)
        }
    }
}
