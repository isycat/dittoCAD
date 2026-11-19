package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.viewport.EdgeKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §2 and §3: the construction tools infer their way. A tap runs the way what is picked places, or
 * opens the tool where none does; the hold menu is there only while a way is inferred, and lists the inferred ways and
 * "Create ... from ..."; the tool's key held opens the tool; in the tool, a way's letter chooses it, and with none
 * chosen, the way is the one the picks place: L, R and a click on a circle; L, two points and Enter; L, a circle and
 * Enter.
 */
@OptIn(ExperimentalTestApi::class)
class InferredToolsTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view get() = sample.view
    private val plate get() = sample.evaluation.bodies.getValue(BodyId(PLATE))
    private val rim: EdgeKey get() =
        Pickables(view.shown).edges.map { it.key }.first { it.body == PLATE && (it.edge.curve as? Circle)?.radius == HOLE_RADIUS }

    // The plate's corners as a click picks them, with the faces that meet there.
    private val cornerKeys by lazy { Pickables(view.shown).vertices.keys.filter { it.body == PLATE } }

    private fun corner(index: Int): VertexKey = cornerKeys[index]

    private fun made(): Datum = (sample.part.features.last().definition as ConstructionFeature).datum

    private fun construct() = assertIs<OpenTool.Construct>(sample.openTool(), "the tool is open").tool

    @Test
    fun aTapWithAWayInferredRunsItAndItsMenuListsTheInferredWaysAndTheTool() {
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        assertTrue(workspace.hasHoldMenu(HoldTools.LINE), "two points infer a line: it has a hold menu")
        val rows = workspace.holdRows(HoldTools.LINE)
        assertEquals(listOf("Line from 2 points", "Create line from ..."), rows.map { it.title }, "the inferred way, then the tool")
        assertEquals(listOf('2', 'L'), rows.map { it.letter }, "each with its letter")
        val before = sample.part.features.size
        workspace.runCommand(Commands.ADD_LINE)
        assertEquals(before + 1, sample.part.features.size, "a tap runs it")
        assertEquals("Line from 2 points", view.announced?.name, "and says which way it took")
        assertNull(workspace.holdMenus.open, "no menu")
        assertIs<Datum.Through>(made(), "the line through the two corners, linked to them")
    }

    @Test
    fun theMenusLastRowOpensTheToolOnWhatIsPicked() {
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        val before = sample.part.features.size
        workspace.holdMenus.open(HoldTools.LINE, workspace)
        assertEquals(HoldTools.LINE, workspace.holdMenus.open)
        assertEquals(0, workspace.holdMenus.lit, "the inferred way is lit")
        workspace.holdMenus.keys(workspace, "L")
        assertNull(workspace.holdMenus.open)
        val tool = construct()
        assertNull(tool.chosen, "no way chosen yet")
        assertEquals("Line from 2 points", tool.shown?.title, "the picks it opened on show their way")
        assertEquals(before + 1, sample.part.features.size, "shown, not yet made")
        sample.applyTool()
        assertIs<Datum.Through>(made())
    }

    @Test
    fun withNoWayInferredATapOpensTheToolAndThereIsNoMenu() {
        HoldTools.ALL.forEach { tool ->
            view.select(Selection.Empty)
            val before = sample.part.features.size
            assertFalse(workspace.hasHoldMenu(tool), "${tool.tool}: no way inferred, no menu")
            workspace.holdMenus.open(tool, workspace)
            assertNull(workspace.holdMenus.open, "${tool.tool}: the menu does not open")
            workspace.runCommand(tool.tool)
            assertNull(workspace.holdMenus.open)
            assertEquals(tool, construct().tool, "${tool.tool}: the tap opens the tool")
            assertEquals(checkNotNull(tool.opener).needs, sample.openTool()?.says, "and says what it waits for")
            assertEquals(before, sample.part.features.size, "${tool.tool}: nothing made")
            sample.cancelTool()
        }
    }

    @Test
    fun theKeyHeldOpensTheToolEvenWithAWayInferred() {
        val keys = workspace.heldKeys
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        val before = sample.part.features.size
        keys.down(workspace, "L", Commands.ADD_LINE)
        keys.recognise(workspace, checkNotNull(keys.held))
        assertTrue(keys.holding(Commands.ADD_LINE), "held: its button lights")
        assertEquals(HoldTools.LINE, construct().tool, "held: the tool opens")
        keys.up(workspace, "L")
        assertNull(workspace.holdMenus.open, "let go: no menu")
        assertEquals(HoldTools.LINE, construct().tool, "and the tool stays open")
        assertEquals(before + 1, sample.part.features.size, "showing what the picks place")
    }

    @Test
    fun whileItsKeyIsHeldTheToolOpensAgainAfterEachOneMade() {
        val keys = workspace.heldKeys
        view.select(Selection.Empty)
        val before = sample.part.features.size
        keys.down(workspace, "L", Commands.ADD_LINE)
        keys.recognise(workspace, checkNotNull(keys.held))
        sample.wayKey("2")
        listOf(0 to 1, 1 to 2).forEachIndexed { made, (a, b) ->
            view.constructClicked(Pick.OnVertex(corner(a)))
            view.constructClicked(Pick.OnVertex(corner(b)))
            sample.applyTool()
            assertEquals(before + made + 1, sample.part.features.size, "held: one line after another")
            assertEquals("Line from 2 points", construct().chosen?.title, "the tool opens again, its way kept")
            assertEquals(Selection.Empty, view.selection, "with nothing picked")
        }
        keys.up(workspace, "L")
        assertEquals(HoldTools.LINE, construct().tool, "let go, it stays open for one more")
        view.constructClicked(Pick.OnVertex(corner(2)))
        view.constructClicked(Pick.OnVertex(corner(3)))
        sample.applyTool()
        assertEquals(before + 3, sample.part.features.size)
        assertNull(sample.openTool(), "and then ends")
    }

    @Test
    fun lThenRThenACircleMakesTheLineFromTheCircle() {
        view.select(Selection.Empty)
        workspace.runCommand(Commands.ADD_LINE)
        assertTrue(sample.wayKey("R"), "R chooses a way in the tool")
        assertEquals("Line from circle", construct().chosen?.title)
        assertEquals("Pick a circle or an arc edge", sample.openTool()?.says, "it says what that way waits for")
        view.constructClicked(Pick.OnEdge(rim))
        assertEquals(true, sample.openTool()?.applies)
        sample.applyTool()
        assertIs<Datum.OnAxis>(made())
        assertEquals("Line from circle", view.announced?.name)
    }

    @Test
    fun lThenTwoPointsThenEnterMakesTheLineBetweenThem() {
        view.select(Selection.Empty)
        workspace.runCommand(Commands.ADD_LINE)
        view.constructClicked(Pick.OnVertex(corner(0)))
        view.constructClicked(Pick.OnVertex(corner(1)))
        assertEquals("Line from 2 points", construct().shown?.title, "two points: the line between them")
        sample.applyTool()
        assertIs<Datum.Through>(made())
        assertEquals("Line from 2 points", view.announced?.name)
    }

    @Test
    fun lThenACircleThenEnterMakesTheLineFromTheCircle() {
        view.select(Selection.Empty)
        workspace.runCommand(Commands.ADD_LINE)
        view.constructClicked(Pick.OnEdge(rim))
        assertEquals("Line from circle", construct().shown?.title)
        sample.applyTool()
        assertIs<Datum.OnAxis>(made())
    }

    @Test
    fun aWayChosenAndThenAutomaticAgainFollowsThePicks() {
        val edge = plate.edges.first { it.curve is Line }
        val faces = plate.faces.filter { face -> edge in face.edges }.map { it.name }.toSet()
        view.select(Selection.Edges(listOf(EdgeKey(PLATE, edge, faces))))
        workspace.runCommand(checkNotNull(HoldTools.LINE.opener).id)
        assertEquals("Line along edge", construct().shown?.title)
        sample.wayKey("R")
        assertNull(construct().made, "a circle's way places nothing from a straight edge")
        sample.chooseWay(null)
        assertEquals("Line along edge", construct().shown?.title, "Automatic again: the way the picks place")
        assertEquals(false, sample.wayKey("Q"), "a letter no way has chooses nothing")
    }

    @Test
    fun keysOnTheWindowChooseTheWayAndEnterMakesIt() = uiTest {
        view.select(Selection.Empty)
        setContent { App(workspace) }
        val window = onNodeWithTag(APP_ROOT)
        window.performKeyInput { pressKey(Key.L) }
        waitForIdle()
        assertEquals(HoldTools.LINE, construct().tool, "L tapped with nothing picked opens the line tool")
        window.performKeyInput { pressKey(Key.R) }
        waitForIdle()
        assertEquals("Line from circle", construct().chosen?.title, "R in the tool chooses Line from circle")
        view.constructClicked(Pick.OnEdge(rim))
        waitForIdle()
        window.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertNull(sample.openTool(), "Enter makes it")
        assertIs<Datum.OnAxis>(made())
    }

    @Test
    fun theWayFieldListsEveryWayAndAutomatic() = uiTest {
        view.select(Selection.Empty)
        setContent { App(workspace) }
        workspace.runCommand(Commands.ADD_POINT)
        waitForIdle()
        onNodeWithTag(CONSTRUCT_WAY).performClick()
        waitForIdle()
        onNodeWithTag("$CONSTRUCT_WAY:$AUTOMATIC_WAY").assertExists()
        HoldTools.POINT.ways.forEach { onNodeWithTag("$CONSTRUCT_WAY:${it.title}").assertExists() }
        onNodeWithTag("$CONSTRUCT_WAY:Point at centre").performClick()
        waitForIdle()
        assertEquals("Point at centre", construct().chosen?.title)
    }

    private companion object {
        const val PLATE = "F1"
        const val HOLE_RADIUS = 8.0
    }
}
