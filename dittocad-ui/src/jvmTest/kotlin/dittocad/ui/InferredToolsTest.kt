package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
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
 * opens the tool where none does; the hold menu is always there, by the key or the button held, and lists "Create ... from
 * ..." first and then every way; a hold is one input, its key's repeats doing nothing; in the tool, a way's letter chooses
 * it, and with none chosen, the way is the one the picks place: L, R and a click on a circle; L, two points and Enter;
 * L, a circle and Enter.
 */
@OptIn(ExperimentalTestApi::class)
class InferredToolsTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view get() = sample.view
    private val plate get() = sample.evaluation.solids.getValue(BodyId(PLATE))
    private val rim: EdgeKey get() =
        Pickables(view.shown).edges.map { it.key }.first { it.body == PLATE && (it.edge.curve as? Circle)?.radius == HOLE_RADIUS }

    // The plate's corners as a click picks them, with the faces that meet there.
    private val cornerKeys by lazy { Pickables(view.shown).vertices.keys.filter { it.body == PLATE } }

    private fun corner(index: Int): VertexKey = cornerKeys[index]

    private fun made(): Datum = (sample.part.features.last().definition as ConstructionFeature).datum

    private fun construct() = assertIs<OpenTool.Construct>(sample.openTool(), "the tool is open").tool

    @Test
    fun aTapWithAWayInferredRunsItAndItsMenuListsEveryWayAndTheTool() {
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        assertTrue(workspace.hasHoldMenu(HoldTools.LINE), "it has a hold menu")
        val rows = workspace.holdRows(HoldTools.LINE)
        assertEquals(listOf(checkNotNull(HoldTools.LINE.opener)) + HoldTools.LINE.ways, rows, "Create line from ... first, then every way")
        assertEquals(rows.size, rows.map { it.letter }.toSet().size, "each with its own letter")
        val before = sample.part.features.size
        workspace.runCommand(Commands.ADD_LINE)
        assertEquals(before + 1, sample.part.features.size, "a tap runs it")
        assertEquals("Line from 2 points", view.announced?.name, "and says which way it took")
        assertNull(workspace.holdMenus.open, "no menu")
        sample.assertMadeTied("the line through the two corners, linked to them")
    }

    @Test
    fun theMenusLastRowOpensTheToolOnWhatIsPicked() {
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        val before = sample.part.features.size
        workspace.holdMenus.open(HoldTools.LINE, workspace)
        assertEquals(HoldTools.LINE, workspace.holdMenus.open)
        assertEquals("Create line from ...", workspace.holdRows(HoldTools.LINE)[workspace.holdMenus.lit].title, "lit")
        workspace.holdMenus.keys(workspace, "Enter")
        assertNull(workspace.holdMenus.open)
        val tool = construct()
        assertNull(tool.chosen, "no way chosen yet")
        assertEquals("Line from 2 points", tool.shown?.title, "the picks it opened on show their way")
        assertEquals(before + 1, sample.part.features.size, "shown, not yet made")
        sample.applyTool()
        sample.assertMadeTied()
    }

    @Test
    fun withNothingPickedTheMenuListsEveryWayAndATapOpensTheTool() {
        HoldTools.ALL.forEach { tool ->
            view.select(Selection.Empty)
            val before = sample.part.features.size
            assertTrue(workspace.hasHoldMenu(tool), "${tool.tool}: nothing picked, still a hold mark")
            workspace.holdMenus.open(tool, workspace)
            assertEquals(tool, workspace.holdMenus.open, "${tool.tool}: its menu")
            assertEquals(
                listOf(checkNotNull(tool.opener)) + tool.ways,
                workspace.holdRows(tool),
                "${tool.tool}: the tool first, then every way",
            )
            assertTrue(workspace.holdRows(tool).all { workspace.available(it.id) }, "${tool.tool}: every row can be chosen")
            assertEquals(checkNotNull(tool.opener).title, workspace.holdRows(tool)[workspace.holdMenus.lit].title, "lit")
            assertNull(sample.openTool(), "${tool.tool}: no tool open behind it")
            workspace.holdMenus.close()
            workspace.runCommand(tool.tool)
            assertNull(workspace.holdMenus.open)
            assertEquals(tool, construct().tool, "${tool.tool}: the tap opens the tool")
            assertEquals(checkNotNull(tool.opener).needs, sample.openTool()?.says, "and says what it waits for")
            assertEquals(before, sample.part.features.size, "${tool.tool}: nothing made")
            sample.cancelTool()
        }
    }

    @Test
    fun theKeyHeldOpensTheMenuWithCreateFromLitAndLetGoItStays() {
        val keys = workspace.heldKeys
        val picked = Selection.Vertices(listOf(corner(0), corner(1)))
        view.select(picked)
        val before = sample.part.features.size
        keys.down(workspace, "L", Commands.ADD_LINE)
        keys.recognise(workspace, checkNotNull(keys.held))
        assertTrue(keys.holding(Commands.ADD_LINE), "held: its button lights")
        assertEquals(HoldTools.LINE, workspace.holdMenus.open, "held: its hold menu opens at once")
        assertNull(sample.openTool(), "and no tool")
        keys.up(workspace, "L")
        assertEquals(HoldTools.LINE, workspace.holdMenus.open, "let go: the menu stays, to choose from")
        assertEquals("Create line from ...", workspace.holdRows(HoldTools.LINE)[workspace.holdMenus.lit].title, "lit")
        assertEquals(picked, view.selection, "what was picked is picked still")
        assertEquals(before, sample.part.features.size, "nothing made")
    }

    @Test
    fun theKeyHeldWithNothingPickedOpensTheMenuOfEveryWay() {
        HoldTools.ALL.forEach { tool ->
            val keys = workspace.heldKeys
            view.select(Selection.Empty)
            keys.down(workspace, "K", tool.tool)
            keys.recognise(workspace, checkNotNull(keys.held))
            keys.up(workspace, "K")
            assertEquals(tool, workspace.holdMenus.open, "${tool.tool}: its menu, every way and Create ... from ...")
            assertEquals(checkNotNull(tool.opener).title, workspace.holdRows(tool)[workspace.holdMenus.lit].title)
            assertNull(sample.openTool(), "${tool.tool}: no tool, no way chosen")
            workspace.holdMenus.close()
        }
    }

    @Test
    fun aHeldKeysRepeatsDoNothing() {
        // P held, with nothing picked: the platform sends P down again and again while it is held. One hold is one
        // input: no way is chosen by the repeats, as "Plane parallel through point" by its letter P was (owner, 2026-11-20).
        val keys = workspace.heldKeys
        view.select(Selection.Empty)
        val before = sample.part.features.size
        assertTrue(workspace.keysTaken("P", "P"), "P goes down")
        assertTrue(workspace.keysTaken("P", "P"), "a repeat before the hold time is taken")
        keys.recognise(workspace, checkNotNull(keys.held))
        repeat(REPEATS) { assertTrue(workspace.keysTaken("P", "P"), "each repeat is taken, doing nothing") }
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "the menu is still open")
        assertEquals("Create plane from ...", workspace.holdRows(HoldTools.PLANE)[workspace.holdMenus.lit].title, "nothing else lit")
        assertNull(sample.openTool(), "no tool, no way chosen")
        keys.up(workspace, "P")
        assertEquals(HoldTools.PLANE, workspace.holdMenus.open, "let go, the menu stays")
        assertEquals(before, sample.part.features.size, "nothing made")
        // Let go, P pressed again is its row's letter in the menu.
        assertTrue(workspace.keysTaken("P", "P"))
        assertNull(workspace.holdMenus.open)
        assertEquals("Plane parallel through point", construct().chosen?.title)
    }

    @Test
    fun everyConstructionToolHeldOffersItsMenuWhateverIsPicked() {
        val keys = workspace.heldKeys
        HoldTools.ALL.forEach { tool ->
            view.select(Selection.Vertices(listOf(corner(0), corner(1))))
            keys.down(workspace, "K", tool.tool)
            keys.recognise(workspace, checkNotNull(keys.held))
            keys.up(workspace, "K")
            assertEquals(tool, workspace.holdMenus.open, "${tool.tool}: its menu")
            assertNull(sample.openTool(), "${tool.tool}: no tool")
            workspace.holdMenus.close()
        }
    }

    @Test
    fun aVertexAloneOffersThePlaneToolToGoOnPickingIn() {
        // A vertex is a start on a plane from 3 points, through a line and a point, and the rest, but places none yet:
        // the bar offers the plane tool, and the vertex is its first pick (owner, 2026-11-20).
        view.select(Selection.Vertices(listOf(corner(0))))
        val bar = workspace.commands.filter { it.onBar(workspace) }.map { it.title }
        assertTrue("Create plane from ..." in bar, "a vertex offers the plane tool: $bar")
        assertFalse("Create line from ..." in bar, "Line through point places a line from it, offered itself: $bar")
        val before = sample.part.features.size
        workspace.runCommand(checkNotNull(HoldTools.PLANE.opener).id)
        assertEquals(HoldTools.PLANE, construct().tool)
        assertEquals(Selection.Vertices(listOf(corner(0))), view.selection, "the vertex is its first pick")
        // Off the line through the first two: a corner of the plate's other side.
        val (a, b) = corner(0).vertex.position to corner(1).vertex.position
        val third = (2 until cornerKeys.size).first { at ->
            val c = corner(at).vertex.position
            ((b - a) cross (c - a)).distanceTo(Vec3(0.0, 0.0, 0.0)) > OFF_LINE
        }
        view.constructClicked(Pick.OnVertex(corner(1)))
        view.constructClicked(Pick.OnVertex(corner(third)))
        assertEquals("Plane from 3 points", construct().shown?.title)
        sample.applyTool()
        assertEquals(before + 1, sample.part.features.size, "one plane through the three")
    }

    @Test
    fun whatIsPickedStartsAToolOnlyWhereNoWayOfItPlacesAndEveryWaySaysWhatItReads() {
        HoldTools.ALL.forEach { tool -> tool.ways.forEach { assertTrue(it.takes.isNotEmpty(), "${it.title} says what it reads") } }
        view.select(Selection.Empty)
        assertFalse(HoldTools.ALL.any { workspace.startsOn(it) }, "nothing picked starts nothing")
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        assertTrue(workspace.startsOn(HoldTools.PLANE), "two points: a start on a plane from 3 points")
        assertFalse(workspace.startsOn(HoldTools.LINE), "Line from 2 points places one")
        view.select(Selection.Edges(listOf(rim)))
        assertFalse(HoldTools.ALL.any { workspace.startsOn(it) }, "a circle places a plane, a line and a point")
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
        sample.assertMadeTied()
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
        sample.assertMadeTied()
        assertEquals("Line from 2 points", view.announced?.name)
    }

    @Test
    fun lThenACircleThenEnterMakesTheLineFromTheCircle() {
        view.select(Selection.Empty)
        workspace.runCommand(Commands.ADD_LINE)
        view.constructClicked(Pick.OnEdge(rim))
        assertEquals("Line from circle", construct().shown?.title)
        sample.applyTool()
        sample.assertMadeTied()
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
        setContent { DittoScreen(workspace) }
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
        sample.assertMadeTied()
    }

    @Test
    fun theWayFieldListsEveryWayAndAutomatic() = uiTest {
        view.select(Selection.Empty)
        setContent { DittoScreen(workspace) }
        workspace.runCommand(Commands.ADD_POINT)
        waitForIdle()
        onNodeWithTag(CONSTRUCT_WAY).performClick()
        waitForIdle()
        onAllNodesWithText(AUTOMATIC_WAY, substring = true).onFirst().assertExists()
        HoldTools.POINT.ways.forEach { onNodeWithText(it.title).assertExists() }
        onNodeWithText("Point at centre").performClick()
        waitForIdle()
        assertEquals("Point at centre", construct().chosen?.title)
    }

    private companion object {
        const val PLATE = "F1"
        const val HOLE_RADIUS = 8.0
    }
}

// How many times a held key repeats in the test: more than once, as a platform repeats it.
private const val REPEATS = 5

// How far off the line through two corners a third must be to make a plane with them.
private const val OFF_LINE = 1e-6
