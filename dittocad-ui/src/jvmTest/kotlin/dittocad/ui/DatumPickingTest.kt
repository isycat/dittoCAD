package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.point
import dittocad.viewport.VertexKey
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Construction geometry in the view (owner reports 231 and 232): planes, lines, rays and points picked with a click and
 * lit under the pointer, a plane only where it is in front of the model; and lines, rays and points made from the
 * action bar and the right button's menu, from what is picked or at the origin.
 */
@OptIn(ExperimentalTestApi::class)
class DatumPickingTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    init {
        sample.view.camera = sample.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
    }

    /** Adds construction geometry [datum], then picks nothing; its feature. */
    private fun place(datum: Datum): FeatureId {
        sample.add("datum", ConstructionFeature(datum))
        sample.view.select(Selection.Empty)
        return sample.part.features.last().id
    }

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val size = view().fetchSemanticsNode().size
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    /** A click at [at] as a hand makes one: the pointer comes to it, then presses and lets go. */
    private fun ComposeUiTest.clickAt(at: Offset, button: MouseButton = MouseButton.Primary) {
        view().performMouseInput { moveTo(at) }
        waitForIdle()
        view().performMouseInput { click(at, button) }
        waitForIdle()
    }

    private fun ComposeUiTest.colourAt(at: Offset): Color {
        val corner = view().fetchSemanticsNode().boundsInRoot.topLeft
        return onRoot().captureToImage().toPixelMap()[(corner.x + at.x).roundToInt(), (corner.y + at.y).roundToInt()]
    }

    private fun distance(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)

    @Test
    fun aPlaneInFrontOfTheModelIsPickedThereAndOneBehindItIsNot() = uiTest {
        val above = place(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm")))
        Workspace(sample, modelDrawing = testModelDrawing()).let { made -> setContent { DittoScreen(made) } }
        // Over the plate's top, the plane above it is nearer the eye.
        clickAt(pixel(Vec3(20.0, 20.0, 20.0)))
        assertEquals(Selection.Feature(above), sample.view.selection, "the plane in front is picked")
        sample.update(above) {
            it.copy(definition = ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "-10 mm"))))
        }
        sample.view.select(Selection.Empty)
        waitForIdle()
        // Elsewhere on the top, so the two clicks are not one double click.
        clickAt(pixel(Vec3(30.0, 25.0, 20.0)))
        assertIs<Selection.Faces>(sample.view.selection, "below the plate, the plate's top is what is picked")
    }

    @Test
    fun aPlaneIsDrawnInDepthHiddenWhereTheModelIsInFrontOfItAndWithNoEdges() = uiTest {
        Workspace(sample, modelDrawing = testModelDrawing()).let { made -> setContent { DittoScreen(made) } }
        // On the plate's top, and in the open beside the plate, as the view draws them without a plane.
        val (top, beside) = pixel(Vec3(20.0, 20.0, 20.0)) to pixel(Vec3(55.0, -10.0, 10.0))
        val (topBefore, besideBefore) = colourAt(top) to colourAt(beside)
        // Through the plate, under its top.
        place(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "10 mm")))
        waitForIdle()
        assertTrue(
            distance(colourAt(top), topBefore) < 0.02f,
            "the plate's top, in front of the plane, is as it was: $topBefore, ${colourAt(top)}",
        )
        assertTrue(
            distance(colourAt(beside), besideBefore) > 0.02f,
            "beside the plate, the plane shows: $besideBefore, ${colourAt(beside)}",
        )
    }

    @Test
    fun aLineRayOrPointIsPickedWithAClickAndLitUnderThePointer() = uiTest {
        val mark = place(Datum.Point(listOf("35 mm", "20 mm", "45 mm")))
        val ray = place(Datum.Line(dittocad.model.document.Axis.X, listOf("0 mm", "60 mm", "50 mm"), Direction.ALONG))
        // The volumes hidden, so nothing of theirs is nearer the pointer.
        sample.view.isolate(Showing(datums = sample.evaluation.datums.keys))
        Workspace(sample, modelDrawing = testModelDrawing()).let { made -> setContent { DittoScreen(made) } }
        val dot = pixel(Vec3(35.0, 20.0, 45.0))
        val before = colourAt(dot)
        view().performMouseInput { moveTo(dot) }
        waitForIdle()
        val lit = colourAt(dot)
        assertTrue(
            distance(lit, DittoColorScheme.primary) < distance(before, DittoColorScheme.primary),
            "the point lights under the pointer: $before, then $lit",
        )
        clickAt(dot)
        assertEquals(Selection.Feature(mark), sample.view.selection, "a click picks the point")
        clickAt(pixel(Vec3(20.0, 60.0, 50.0)))
        assertEquals(Selection.Feature(ray), sample.view.selection, "a click on the ray picks it")
    }

    @Test
    fun linesAndPointsAreMadeFromTheMenuAndALineRunsOneWayAsARay() = uiTest {
        val workspace = Workspace(sample, modelDrawing = testModelDrawing())
        setContent { DittoScreen(workspace) }
        val corner = sample.evaluation.solids.getValue(dittocad.model.document.BodyId("F1")).edges
            .flatMap { listOf(it.startVertex, it.endVertex) }.first { it.position == Vec3(0.0, 0.0, 20.0) }
        // Nothing picked: the line tool opens, and P in it chooses Line through point, which waits for its point.
        clickAt(pixel(Vec3(55.0, 20.0, 80.0)), MouseButton.Secondary)
        onNodeWithText("Add construction line").performClick()
        waitForIdle()
        assertIs<OpenTool.Construct>(sample.openTool(), "the line tool opens")
        sample.wayKey("P")
        assertEquals("Line through point", (sample.openTool() as OpenTool.Construct).tool.chosen?.title)
        sample.view.constructClicked(Pick.OnVertex(VertexKey("F1", corner, emptySet())))
        sample.applyTool()
        waitForIdle()
        val line = sample.part.features.last()
        val through = assertIs<Datum.Line>((line.definition as ConstructionFeature).datum, "a plain line")
        assertEquals(DatumGeometry.Line(Vec3(0.0, 0.0, 20.0), Vec3.Z), sample.evaluation.datums[line.id], "through the corner")
        // A ray is a line whose Runs is one way (regression case 608).
        sample.update(line.id) { it.copy(definition = ConstructionFeature(through.copy(runs = Direction.ALONG))) }
        assertEquals(DatumGeometry.Line(Vec3(0.0, 0.0, 20.0), Vec3.Z, ray = true), sample.evaluation.datums[line.id])
        // A corner picked: a point there.
        sample.view.select(Selection.Vertices(listOf(VertexKey("F1", corner, emptySet()))))
        waitForIdle()
        // With something picked the bar offers what acts on it, not what makes something new (regression case 288).
        onNode(hasContentDescription("Add construction point") and hasAnyAncestor(hasTestTag(ACTION_BAR))).assertDoesNotExist()
        onNode(hasContentDescription("Point at vertex", substring = true) and hasAnyAncestor(hasTestTag(ACTION_BAR))).performClick()
        waitForIdle()
        // Linked to the faces meeting at the corner, so it follows the corner as edits move it (owner, 2026-11-20).
        val point = sample.part.features.last()
        assertIs<Datum.Point>((point.definition as ConstructionFeature).datum, "a plain point")
        val anchor = assertIs<Anchor.Corner>(sample.document.snapLinks.single { it.handle.of == HandleOwner.Feature(point.id) }.to)
        assertEquals(listOf(0.0, 0.0, 20.0), anchor.near)
        assertTrue(checkNotNull(anchor.point(sample.evaluation.solids)).distanceTo(Vec3(0.0, 0.0, 20.0)) < 1e-9, "found at the corner")
        assertEquals(Selection.Feature(sample.part.features.last().id), sample.view.selection, "the new point is selected")
    }
}
