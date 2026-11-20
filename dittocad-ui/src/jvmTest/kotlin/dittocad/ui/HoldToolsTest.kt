package dittocad.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Part
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §3 and §5: a tap on a construction tool runs the one method the selection places and pulses its
 * name, and opens the tool where several or none do; a held press opens the menu, there only while a method is
 * inferred, Create ... from ... lit; the menu runs a row by its letter and closes on Escape.
 */
@OptIn(ExperimentalTestApi::class)
class HoldToolsTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val sketching = Session(Part(), "bracket")
    private val drawing = Workspace(sketching)
    private val plate get() = sample.evaluation.bodies.getValue(BodyId("F1"))
    private val corners get() = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }

    private fun pick(count: Int) = sample.view.select(Selection.Vertices(corners.take(count).map { VertexKey("F1", it, emptySet()) }))

    private fun added(): Datum = (sample.part.features.last().definition as ConstructionFeature).datum

    @Test
    fun theOneWayTheSelectionAllowsRunsAtOnceAndSaysWhichItChose() {
        val bottom = corners.filter { it.position.z == 0.0 }.take(3)
        sample.view.select(Selection.Vertices(bottom.map { VertexKey("F1", it, emptySet()) }))
        workspace.runCommand(Commands.ADD_PLANE)
        assertIs<Datum.Through>(added())
        assertEquals("Plane from 3 points", sample.view.announced?.name)
        assertNull(workspace.holdMenus.open, "no menu: there was one way")
        pick(2)
        workspace.runCommand(Commands.ADD_POINT)
        val midpoint = sample.evaluation.datums[sample.part.features.last().id] as DatumGeometry.Point
        assertEquals(0.0, midpoint.at.distanceTo((corners[0].position + corners[1].position) / 2.0), 1e-4)
        assertEquals("Point at midpoint", sample.view.announced?.name)
    }

    @Test
    fun severalMethodsInferredATapOpensTheToolAndTheMenuRunsARowByItsLetter() {
        val midpoint = { session: Session -> ConstructionPicks.midpointOf(session)?.let(ConstructionPicks::pointAt) }
        val tool = HoldTool(
            Commands.ADD_POINT,
            listOf(
                Way(Commands.POINT_AT_MIDPOINT, "Point at &midpoint", "point", datum = midpoint),
                Way(Commands.POINT_AT_CENTROID, "Point at c&entroid", "point", datum = midpoint),
            ),
            HoldKind.INFERRED,
            "point",
        )
        pick(2)
        val before = sample.part.features.size
        workspace.tapTool(tool)
        assertIs<OpenTool.Construct>(sample.openTool(), "two methods: the tool opens to choose")
        sample.cancelTool()
        assertEquals(before, sample.part.features.size, "and nothing is made")
        pick(2)
        workspace.holdMenus.open(tool, workspace)
        assertEquals(0, workspace.holdMenus.lit, "Create point from ..., the first row, is lit")
        assertEquals(listOf("Create point from ...", "Point at midpoint", "Point at centroid"), workspace.holdRows(tool).map { it.title })
        assertEquals(false, workspace.holdMenus.keys(workspace, "Q"), "a letter no row has does nothing")
        workspace.holdMenus.keys(workspace, "M")
        assertNull(workspace.holdMenus.open, "a row's letter runs it and closes the menu")
        assertEquals(before + 1, sample.part.features.size)
    }

    @Test
    fun theHoldMarkIsASmallDimTriangleOnTheButtonsEdgeApartFromItsIcon() = uiTest {
        sketching.newSketch()
        val border = DittoColorScheme.outlineVariant
        val icon = DittoColorScheme.onSurface
        setContent { App(drawing) }
        val button = onNodeWithContentDescription(circleButton()).fetchSemanticsNode().boundsInRoot
        val marks = onAllNodesWithTag(HOLD_MARK, useUnmergedTree = true)
        val mark = marks.fetchSemanticsNodes().map { it.boundsInRoot }.single { button.overlaps(it) }
        with(density) {
            // Seen at a glance (owner, 2026-11-17), yet a mark, not a button.
            assertTrue(mark.width >= 7.dp.toPx() && mark.width <= 8.dp.toPx() + 0.5f, "small, not ${mark.width}px")
            assertTrue(button.right - mark.right <= 2.dp.toPx() && button.bottom - mark.bottom <= 2.dp.toPx(), "at the edge")
        }
        // The tick is drawn in the border's tone, and nowhere in the icon's.
        val image = marks[0].captureToImage().toPixelMap()
        val pixels = (0 until image.width).flatMap { x -> (0 until image.height).map { y -> image[x, y].toArgb() } }.toSet()
        assertTrue(border.toArgb() in pixels, "in the border's tone")
        assertTrue(icon.toArgb() !in pixels, "not the icon's")
    }

    @Test
    fun aClickOnTheMarksCornerOpensTheMenuAndDrawsNothing() = uiTest {
        sketching.newSketch()
        setContent { App(drawing) }
        val button = onNodeWithContentDescription(circleButton()).fetchSemanticsNode().boundsInRoot
        val corners = onAllNodesWithTag(HOLD_MARK_AREA, useUnmergedTree = true)
        val index = corners.fetchSemanticsNodes().indexOfFirst { button.overlaps(it.boundsInRoot) }
        corners[index].performClick()
        waitForIdle()
        assertEquals(SketchWays.of(SketchTool.CIRCLE), drawing.holdMenus.open, "a click on the corner opens the circle's menu")
        assertEquals(SketchTool.SELECT, sketching.view.sketch.tool, "and takes no tool yet")
    }

    @Test
    fun aConstructionToolWithNothingPickedHasItsMarkAndAHeldPressOpensItsMenu() = uiTest {
        sample.view.select(Selection.Empty)
        setContent { App(workspace) }
        assertTrue(onAllNodesWithTag(HOLD_MARK).fetchSemanticsNodes().size >= HoldTools.ALL.size, "each construction tool shows its mark")
        val plane = workspace.commands.first { it.id == Commands.ADD_PLANE }
        val before = sample.part.features.size
        onNodeWithContentDescription(plane.title + keysOf(workspace, plane.id)).performTouchInput { longClick() }
        waitForIdle()
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "nothing picked: the menu of every method (owner, 2026-11-20)")
        assertNull(sample.openTool(), "no tool")
        assertEquals(before, sample.part.features.size, "and nothing made")
    }

    @Test
    fun theMenuListsEveryWayAndTheToolAndEscapeClosesIt() = uiTest {
        setContent { App(workspace) }
        val bottom = corners.filter { it.position.z == 0.0 }.take(3)
        sample.view.select(Selection.Vertices(bottom.map { VertexKey("F1", it, emptySet()) }))
        workspace.holdMenus.open(HoldTools.PLANE, workspace)
        waitForIdle()
        onNodeWithTag("Plane from 3 points").assertIsEnabled()
        onNodeWithTag("Create plane from ...").assertIsEnabled()
        onNodeWithTag("Plane on face").assertIsEnabled()
        assertEquals("Create plane from ...", workspace.holdRows(HoldTools.PLANE)[workspace.holdMenus.lit].title, "lit")
        workspace.popups.closeNewest()
        waitForIdle()
        assertNull(workspace.holdMenus.open, "Escape closes it")
        onNodeWithTag(HOLD_MENU).assertDoesNotExist()
    }

    private fun circleButton() = SketchTool.CIRCLE.title + keysOf(drawing, SketchCommands.toolCommand(SketchTool.CIRCLE))
}
