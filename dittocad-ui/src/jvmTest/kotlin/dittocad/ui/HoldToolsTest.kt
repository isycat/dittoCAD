package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import dittocad.model.document.BodyId
import dittocad.model.document.Part
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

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
    private val plate get() = sample.evaluation.solids.getValue(BodyId("F1"))
    private val corners get() = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }

    private fun pick(count: Int) = sample.view.select(Selection.Vertices(corners.take(count).map { VertexKey("F1", it, emptySet()) }))

    @Test
    fun theOneWayTheSelectionAllowsRunsAtOnceAndSaysWhichItChose() {
        val bottom = corners.filter { it.position.z == 0.0 }.take(3)
        sample.view.select(Selection.Vertices(bottom.map { VertexKey("F1", it, emptySet()) }))
        workspace.runCommand(Commands.ADD_PLANE)
        sample.assertMadeTied()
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
    fun aClickOnTheButtonsCornerOpensTheMenuAndDrawsNothing() = uiTest {
        sketching.newSketch()
        setContent { DittoScreen(drawing) }
        onNodeWithContentDescription(SketchTool.CIRCLE.title).performMouseInput { click(Offset(width - 2f, height - 2f)) }
        waitForIdle()
        onNodeWithText("Circle from 3 points").assertExists()
        assertEquals(SketchTool.SELECT, sketching.view.sketch.tool, "no tool is taken yet")
    }

    @Test
    fun aHeldPressOnAConstructionToolWithNothingPickedOpensItsMenu() = uiTest {
        sample.view.select(Selection.Empty)
        setContent { DittoScreen(workspace) }
        val plane = workspace.commands.first { it.id == Commands.ADD_PLANE }
        val before = sample.part.features.size
        onNodeWithContentDescription(plane.title).performTouchInput { longClick() }
        waitForIdle()
        // Nothing picked: the menu of every method.
        workspace.holdRows(HoldTools.PLANE).forEach { onNodeWithText(it.title).assertExists() }
        assertNull(sample.openTool(), "no tool")
        assertEquals(before, sample.part.features.size, "and nothing made")
    }

    @Test
    fun theMenuListsEveryWayAndTheToolAndEscapeClosesIt() = uiTest {
        setContent { DittoScreen(workspace) }
        val bottom = corners.filter { it.position.z == 0.0 }.take(3)
        sample.view.select(Selection.Vertices(bottom.map { VertexKey("F1", it, emptySet()) }))
        workspace.holdMenus.open(HoldTools.PLANE, workspace)
        waitForIdle()
        onNodeWithText("Plane from 3 points").assertIsEnabled()
        onNodeWithText("Create plane from ...").assertIsEnabled()
        onNodeWithText("Plane on face").assertIsEnabled()
        assertEquals("Create plane from ...", workspace.holdRows(HoldTools.PLANE)[workspace.holdMenus.lit].title, "lit")
        workspace.popups.closeNewest()
        waitForIdle()
        assertNull(workspace.holdMenus.open, "Escape closes it")
        onNodeWithTag(HOLD_MENU).assertDoesNotExist()
    }
}
