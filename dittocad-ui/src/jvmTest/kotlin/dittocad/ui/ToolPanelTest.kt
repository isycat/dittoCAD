package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every tool open shows its panel, with nothing selected as with something, its Apply and Cancel named without keys,
 * which are in their tooltips; picking while the move tool is
 * open changes what it moves, and picking nothing leaves it open and shown (docs/ux-standards.md §8).
 */
@OptIn(ExperimentalTestApi::class)
class ToolPanelTest {
    private val withImage = SampleModel.document().adding("plan", ImageFeature(onePixel(), width = "20 mm"))
    private val image = withImage.second
    internal val sample = Session(withImage.first, SampleModel.TITLE)
    internal val workspace = Workspace(sample)
    private val plate = BodyId("F1")

    /**
     * Opens [kind] as a person would leave it, with nothing selected after: a new kind of tool does not compile here
     * until it is opened and checked.
     */
    internal fun open(kind: OpenTool) {
        when (kind) {
            is OpenTool.Move -> {
                sample.view.select(Selection.Body(plate))
                sample.openMove(ToolHandle.MOVE)
                // Picking nothing would apply the move, as Apply does: it is left with the plate picked.
                return
            }
            is OpenTool.Cut -> {
                sample.view.select(Selection.Body(plate))
                sample.openCut()
            }
            is OpenTool.ScaleByDimension -> {
                sample.view.select(Selection.Feature(image))
                assertTrue(workspace.runCommand(ImageCommands.SCALE_BY_DIMENSION))
            }
            // A construction way chosen with nothing picked, waiting for its picks.
            is OpenTool.Construct -> {
                sample.view.select(Selection.Empty)
                workspace.runWay(HoldTools.PLANE.ways.first { it.id == Commands.PLANE_THROUGH_POINTS })
            }
            // A tool chosen with nothing picked, waiting for its picks.
            is OpenTool.Awaiting -> {
                sample.view.select(Selection.Empty)
                assertTrue(workspace.runCommand(Commands.DRAFT))
            }
            OpenTool.Reach -> {
                sample.view.select(Selection.Feature(FeatureId("F1")))
                sample.view.reaching = Reaching(FeatureId("F1"), assertNotNull(handlesShown(sample)).second.first())
            }
            OpenTool.PickFace -> sample.view.pickingFace = FeatureId("F1")
            OpenTool.PickAxis -> {
                sample.view.pickingFace = FeatureId("F1")
                sample.view.pickingAxisOf = 0
            }
            OpenTool.PickCurves -> sample.view.pickingCurves = CurvePicking(FeatureId("F1"))
            // A fillet as it is made opens in its own context, taking the edges clicked next.
            is OpenTool.Operation -> {
                val edge = Blends.edgesBetween(sample.evaluation.solids.getValue(plate), FaceName("F1.top"), FaceName("F1.side0")).first()
                sample.view.select(Selection.Edges(listOf(EdgeKey(plate.value, edge, setOf(FaceName("F1.top"), FaceName("F1.side0"))))))
                assertTrue(workspace.runCommand(Commands.FILLET))
                return
            }
        }
        sample.view.select(Selection.Empty)
    }

    internal val kinds = listOf(
        OpenTool.Move(MoveTool(emptyList(), ToolHandle.MOVE)),
        OpenTool.Cut(CutTool(listOf(plate))),
        OpenTool.ScaleByDimension(ImageScaleTool(FeatureId("F1"), emptyList())),
        OpenTool.Construct(ConstructTool(HoldTools.PLANE, HoldTools.PLANE.ways.first(), Selection.Empty)),
        OpenTool.Awaiting(WaitingTool(workspace.commands.first { it.id == Commands.DRAFT }, "", Selection.Empty, { false }) {}),
        OpenTool.Reach,
        OpenTool.PickFace,
        OpenTool.PickCurves,
        OpenTool.Operation(sample.part.features.first()),
    )

    @Test
    fun everyToolOpenShowsItsPanelWithApplyAndCancel() = kinds.forEach { kind ->
        val fresh = ToolPanelTest()
        fresh.open(kind)
        uiTest {
            setContent { DittoScreen(fresh.workspace) }
            waitForIdle()
            onNodeWithTag(TOOL_PANEL).assertIsDisplayed()
            val apply = onNodeWithText(APPLY)
            apply.assertIsDisplayed()
            if (kind.applies) apply.assertIsEnabled() else apply.assertIsNotEnabled()
            onNodeWithText(CANCEL).assertIsDisplayed().assertIsEnabled()
        }
        assertEquals(kind::class, fresh.sample.openTool()?.let { it::class }, "$kind is open")
        fresh.sample.cancelTool()
        assertEquals(null, fresh.sample.openTool(), "$kind is cancelled")
    }

    /**
     * Cancel and Escape each take back all a tool did and close it, back to plain picking: nothing left
     * open, nothing changed, no step to undo or redo.
     */
    @Test
    fun cancelTakesBackAllEveryToolDidAndLeavesIt() = kinds.forEach { kind ->
        listOf<(ToolPanelTest) -> Unit>(
            { it.sample.cancelTool() },
            { it.assertRan(assertNotNull(it.workspace.keymap.commandFor("Escape", it.workspace.keyScopes()))) },
        ).forEach { cancel ->
            val fresh = ToolPanelTest()
            val before = fresh.sample.document
            val steps = fresh.sample.historyLength
            fresh.open(kind)
            assertEquals(kind::class, fresh.sample.openTool()?.let { it::class }, "$kind is open")
            cancel(fresh)
            assertNull(fresh.sample.openTool(), "$kind is closed")
            assertNull(fresh.sample.view.operation, "$kind leaves no context open")
            assertEquals(before, fresh.sample.document, "$kind took back all it did")
            assertEquals(steps, fresh.sample.historyLength, "$kind left no step to undo")
            assertFalse(fresh.sample.canRedo, "$kind left none to redo")
        }
    }

    /**
     * Undo (Ctrl+Z) leaves every tool as Escape does, all it did not yet applied taken back, nothing open after it and
     * nothing changed. A feature just made in its own context had its making as a step already: undo takes that step
     * back, which can be redone; every other tool leaves no step to redo (docs/ux-standards.md §11).
     */
    @Test
    fun undoLeavesEveryToolTakingBackWhatItDid() = kinds.forEach { kind ->
        val fresh = ToolPanelTest()
        val before = fresh.sample.document
        val steps = fresh.sample.historyLength
        fresh.open(kind)
        assertEquals(kind::class, fresh.sample.openTool()?.let { it::class }, "$kind is open")
        fresh.assertRan(assertNotNull(fresh.workspace.keymap.commandFor("Ctrl+Z", fresh.workspace.keyScopes())))
        assertNull(fresh.sample.openTool(), "$kind is closed")
        assertNull(fresh.sample.view.operation, "$kind leaves no context open")
        assertEquals(before, fresh.sample.document, "$kind took back all it did")
        assertEquals(steps, fresh.sample.historyLength, "$kind left no step to undo")
        assertEquals(kind is OpenTool.Operation, fresh.sample.canRedo, "$kind: only a making already a step is redone")
    }

    /**
     * In a feature opened to edit, Ctrl+Z takes back one change at a time, each redoable; with none left since it was
     * opened, the next closes it as Escape does, nothing changed (docs/decisions.md, 14).
     */
    @Test
    fun ctrlZStepsBackInAnOpenFeatureThenClosesIt() {
        val (part, chamfer) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first.adding(
            "chamfer",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))), "2 mm", BlendShape.CHAMFER),
        )
        val session = Session(part, "blend")
        val keys = Workspace(session)
        val undo = assertNotNull(keys.keymap.commandFor("Ctrl+Z", keys.keyScopes()))
        session.view.enter(null, chamfer)
        val opened = session.document
        fun edges() = (session.part.feature(chamfer).definition as BlendFeature).edges.size
        fun edge(a: String, b: String): Pick {
            val shown = session.view.shown.bodies.first()
            val (one, other) = listOf(a, b).map { name -> shown.body.faces.single { it.name.value == name } }
            return Pick.OnEdge(EdgeKey(shown.id, one.edges.single { it in other.edges }, setOf(one.name, other.name)))
        }
        session.pickThrough(edge("F1.top", "F1.side0"), adding = false)
        session.pickThrough(edge("F1.top", "F1.side2"), adding = false)
        assertEquals(3, edges(), "two changes made in it")
        assertTrue(keys.runCommand(undo))
        assertEquals(2, edges(), "the first Ctrl+Z takes back the last change")
        assertEquals(chamfer, session.view.operation, "and leaves it open")
        assertTrue(keys.runCommand(undo))
        assertEquals(1, edges(), "the second takes back the first change")
        assertEquals(chamfer, session.view.operation, "and leaves it open")
        assertTrue(keys.runCommand(undo))
        assertNull(session.view.operation, "with no change left, the third closes it")
        assertNull(session.openTool(), "nothing is left open")
        assertEquals(opened, session.document, "nothing changed")
        session.redo()
        assertEquals(2, edges(), "each change taken back can be redone")
    }

    private fun assertRan(command: String) = assertTrue(workspace.runCommand(command), "$command ran")

    @Test
    fun pickingWhileMovingChangesWhatMoves() {
        open(OpenTool.Move(MoveTool(emptyList(), ToolHandle.MOVE)))
        val tool = assertNotNull(sample.view.tool)
        assertEquals(listOf<Mover>(Mover.Volume(plate.creator)), tool.movers)
        assertEquals(true, inspectorShows(workspace, sample), "its panel shows")
        assertEquals(true, handlesShown(sample)?.second?.isNotEmpty(), "its handle stays")
        val block = sample.evaluation.bodies.keys.first { it != plate && sample.movableBodies(Selection.Body(it)).isNotEmpty() }
        sample.view.select(Selection.Body(block))
        assertEquals(listOf<Mover>(Mover.Volume(block.creator)), tool.movers, "it moves what is picked now")
    }

    /** Picking nothing while moving applies the move. */
    @Test
    fun pickingNothingWhileMovingAppliesTheMove() {
        open(OpenTool.Move(MoveTool(emptyList(), ToolHandle.MOVE)))
        sample.dragTo(null, listOf(Change(Target.Location(Mover.Volume(plate.creator), 2), "12 mm")))
        val steps = sample.undoSteps.size
        sample.view.select(Selection.Empty)
        assertNull(sample.view.tool, "the move is applied and closed")
        assertEquals(steps + 1, sample.undoSteps.size, "as one edit")
        assertEquals("12 mm", sample.part.feature(plate.creator).location[2])
    }

    /**
     * The move tool is in one mode at a time, Move or Rotate, its toggle at its head naming both and lit on the one it
     * is in; each mode shows its own values and picks alone, location in Move and rotation in Rotate, and no line of
     * explanation naming a key. Scale is no mode of it: its toggle never names it.
     */
    @Test
    fun moveAndRotateAreModesEachShowingOnlyItsOwnFields() {
        val own = mapOf(
            ToolHandle.MOVE to listOf(POINT_TO_POINT, LOCATION_ROW),
            ToolHandle.ROTATE to listOf(PICK_AXIS, PICK_PIVOT, ROTATION_ROW),
        )
        // A row's label is words; its fields are described by it too.
        val says = { name: String -> if (name == LOCATION_ROW || name == ROTATION_ROW) hasText(name) else called(name) }
        own.forEach { (handle, shown) ->
            val fresh = ToolPanelTest()
            fresh.sample.view.select(Selection.Body(plate))
            fresh.sample.openMove(handle)
            uiTest {
                setContent { DittoScreen(fresh.workspace) }
                waitForIdle()
                own.keys.forEach { onNode(mode(it)).assertIsDisplayed() }
                assertEquals(0, onAllNodes(mode(ToolHandle.SCALE)).fetchSemanticsNodes().size, "no Scale mode")
                assertEquals(0, onAllNodesWithText(ToolHandle.SCALE.title).fetchSemanticsNodes().size, "${handle.title} shows no Scale")
                shown.forEach { onAllNodes(says(it)).assertCountEquals(1) }
                (own.values.flatten() - shown.toSet()).forEach { other ->
                    assertEquals(0, onAllNodes(says(other)).fetchSemanticsNodes().size, "${handle.title} shows no $other")
                }
                assertEquals(0, onAllNodesWithText("Space switches", substring = true).fetchSemanticsNodes().size, "no line naming a key")
            }
        }
    }

    /** The scale tool is a tool of its own: headed by its name, no toggle of modes, its factor and what it scales alone. */
    @Test
    fun theScaleToolHasItsOwnPanelAndNoModes() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.SCALE)
        assertEquals(ToolHandle.SCALE, sample.view.tool?.handle)
        uiTest {
            setContent { DittoScreen(workspace) }
            waitForIdle()
            ToolHandle.entries.forEach {
                assertEquals(0, onAllNodes(mode(it)).fetchSemanticsNodes().size, "no ${it.title} mode")
            }
            // Its heading and its factor's row, both named Scale.
            onAllNodesWithText(ToolHandle.SCALE.title).assertCountEquals(2)
            onNodeWithText(SCALING).assertIsDisplayed()
            listOf(MOVING, LOCATION_ROW, ROTATION_ROW, POINT_TO_POINT, PICK_AXIS, PICK_PIVOT).forEach { other ->
                assertEquals(0, onAllNodesWithText(other).fetchSemanticsNodes().size, "Scale shows no $other")
            }
        }
    }

    /** A click on another mode switches the open tool to it, letting go of a pick the mode left waited for. */
    @Test
    fun clickingAModeSwitchesTheToolToIt() {
        sample.view.select(Selection.Body(plate))
        sample.openMove(ToolHandle.MOVE)
        val tool = assertNotNull(sample.view.tool)
        tool.waitingFor = Waiting.POINTS
        uiTest {
            setContent { DittoScreen(workspace) }
            waitForIdle()
            onNode(mode(ToolHandle.ROTATE)).performClick()
            waitForIdle()
            assertEquals(ToolHandle.ROTATE, sample.view.tool?.handle, "Rotate chosen")
            assertNull(tool.waitingFor, "point to point no longer waits")
            onNodeWithText(ROTATION_ROW).assertIsDisplayed()
            assertEquals(0, onAllNodesWithText(LOCATION_ROW).fetchSemanticsNodes().size, "Rotate shows no location")
            onNode(mode(ToolHandle.MOVE)).performClick()
            waitForIdle()
            assertEquals(ToolHandle.MOVE, sample.view.tool?.handle, "Move chosen again")
        }
        assertTrue(tool === sample.view.tool, "the same tool, still open")
    }

    /** The move tool's switch to mode [handle]. */
    private fun mode(handle: ToolHandle) = hasText(handle.title) and hasAnyAncestor(hasTestTag(TOOL_MODES))
}
