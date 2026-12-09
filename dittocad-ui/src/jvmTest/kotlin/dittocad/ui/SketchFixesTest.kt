package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How defined a sketch is, made clear: each free point says which way it can go and is dimensioned or fixed from the
 * list of what can move, Fully define dimensions all of it at once, one edit to undo, and an over-constrained sketch
 * lists what cannot all hold, each to delete.
 */
@OptIn(ExperimentalTestApi::class)
class SketchFixesTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun line(from: Vec2, to: Vec2) {
        part.newSketch()
        workspace.runKeys("L")
        pointer().click(pixel(from.x, from.y), adding = false)
        pointer().click(pixel(to.x, to.y), adding = false)
        workspace.runKeys("Escape")
    }

    @Test
    fun aPointOnALevelLineSaysItSlidesAcross() {
        line(Vec2(10.0, 10.0), Vec2(40.0, 30.0))
        val end = definition().curves.single().points.last()
        part.editSketch(sketch) { it.constrained(SketchConstraint.Fixed(it.curves.single().points.first())) }
        part.editSketch(sketch) { it.constrained(SketchConstraint.Horizontal(it.curves.single().id)) }
        assertEquals("slides left and right", motionText(solved().freedom.motions.getValue(end)))
        val free = solved().freedom.motions.keys.single()
        assertEquals(end, free)
        assertEquals("moves anywhere", motionText(listOf(Vec2(1.0, 0.0), Vec2(0.0, 1.0))))
        assertEquals("slides along a line at 45°", motionText(listOf(Vec2(0.7071, 0.7071))))
    }

    @Test
    fun fullyDefiningLeavesNothingFreeAndUndoesAsOne() {
        line(Vec2(10.0, 10.0), Vec2(40.0, -30.0))
        val before = definition()
        assertTrue(solved().freedom.count > 0)
        val taken = part.fullyDefine(sketch)
        assertEquals(0, solved().freedom.count, "fully defined")
        assertEquals(4, taken)
        assertTrue(solved().conflicting.isEmpty())
        // Where it was drawn: the far end 40 across and 30 down from the origin.
        val end = solved().geometry.points.getValue(definition().curves.single().points.last())
        assertTrue(end.distanceTo(Vec2(40.0, -30.0)) < 1e-6, "the line stayed where it was drawn: $end")
        part.undo()
        assertEquals(before.constraints, definition().constraints, "one undo takes it all back")
    }

    @Test
    fun theListOfWhatCanMoveDimensionsOnePoint() = uiTest {
        line(Vec2(10.0, 10.0), Vec2(40.0, 30.0))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag(SKETCH_FREEDOM).performClick()
        waitForIdle()
        assertTrue(part.view.sketch.showingFreedom, "the open list shows each free point's ways in the drawing")
        val left = solved().freedom.count
        onAllNodes(hasText("Dimension") and hasTestTag(FREE_ROW).let { androidx.compose.ui.test.hasAnyAncestor(it) })[0]
            .performClick()
        waitForIdle()
        assertEquals(left - 2, solved().freedom.count, "a point free both ways is dimensioned both ways")
    }

    @Test
    fun anOverConstrainedSketchListsWhatCannotHoldToDelete() = uiTest {
        line(Vec2(10.0, 10.0), Vec2(40.0, 30.0))
        val (a, b) = definition().curves.single().points
        part.editSketch(sketch) { it.constrained(SketchConstraint.HorizontalDistance(a, b, "30 mm")) }
        part.editSketch(sketch) { it.constrained(SketchConstraint.HorizontalDistance(a, b, "20 mm")) }
        assertTrue(solved().conflicting.isNotEmpty(), "two widths cannot both hold")
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertTrue(freedomText(solved()).startsWith("Over-constrained"))
        onNodeWithTag(SKETCH_FREEDOM).performClick()
        waitForIdle()
        val rows = onAllNodes(hasTestTag(CONFLICT_ROW)).fetchSemanticsNodes()
        assertEquals(solved().conflicting.size, rows.size)
        onAllNodes(
            androidx.compose.ui.test.hasContentDescription(DELETE_TITLE) and
                androidx.compose.ui.test.hasAnyAncestor(hasTestTag(CONFLICT_ROW)),
        )[0].performClick()
        waitForIdle()
        assertTrue(solved().conflicting.isEmpty(), "deleting one settles it: ${definition().constraints}, ${solved().conflicting}")
    }
}
