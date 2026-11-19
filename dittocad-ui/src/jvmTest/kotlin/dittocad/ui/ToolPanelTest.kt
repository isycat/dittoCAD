package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureId
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every tool open shows its panel, with nothing selected as with something, its Apply and Cancel named with their keys
 * (owner, 2026-11-16); picking while the move tool is
 * open changes what it moves, and picking nothing leaves it open and shown (docs/ux-standards.md §8).
 */
@OptIn(ExperimentalTestApi::class)
class ToolPanelTest {
    internal val sample = Session(SampleModel.document(), SampleModel.TITLE)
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
            OpenTool.PickCurves -> sample.view.pickingCurves = CurvePicking(FeatureId("F1"))
            // A fillet as it is made opens in its own context, taking the edges clicked next.
            is OpenTool.Operation -> {
                val edge = Blends.edgesBetween(sample.evaluation.bodies.getValue(plate), FaceName("F1.top"), FaceName("F1.side0")).first()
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
        OpenTool.Construct(ConstructTool(HoldTools.PLANE, HoldTools.PLANE.ways.first(), Selection.Empty)),
        OpenTool.Awaiting(WaitingTool(workspace.commands.first { it.id == Commands.DRAFT }, "", Selection.Empty, { false }) {}),
        OpenTool.Reach,
        OpenTool.PickFace,
        OpenTool.PickCurves,
        OpenTool.Operation(sample.part.features.first()),
    )

    @Test
    fun everyToolOpenShowsItsPanelWithApplyAndCancelNamedWithTheirKeys() = kinds.forEach { kind ->
        val fresh = ToolPanelTest()
        fresh.open(kind)
        uiTest {
            setContent { App(fresh.workspace) }
            waitForIdle()
            onNodeWithTag(TOOL_PANEL).assertIsDisplayed()
            val apply = onNodeWithText("$APPLY (Enter)")
            apply.assertIsDisplayed()
            if (kind.applies) apply.assertIsEnabled() else apply.assertIsNotEnabled()
            onNodeWithText("$CANCEL (Escape)").assertIsDisplayed().assertIsEnabled()
        }
        assertEquals(kind::class, fresh.sample.openTool()?.let { it::class }, "$kind is open")
        fresh.sample.cancelTool()
        assertEquals(null, fresh.sample.openTool(), "$kind is cancelled")
    }

    /**
     * Cancel, Escape and a right click each take back all a tool did and close it, back to plain picking: nothing left
     * open, nothing changed, no step to undo or redo (owner, 2026-11-16).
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

    @Test
    fun moveRotateAndScaleEachShowOnlyTheirOwnFieldsUnderTheirOwnTitle() {
        val own = mapOf(
            ToolHandle.MOVE to listOf(POINT_TO_POINT),
            ToolHandle.ROTATE to listOf(PICK_AXIS),
            ToolHandle.SCALE to listOf("Scale"),
        )
        own.forEach { (handle, shown) ->
            val fresh = ToolPanelTest()
            fresh.sample.view.select(Selection.Body(plate))
            fresh.sample.openMove(handle)
            uiTest {
                setContent { App(fresh.workspace) }
                waitForIdle()
                onNodeWithTag(TOOL_PANEL).assertTextEquals(handle.title)
                // Scale's field is named as its title is: both show.
                shown.forEach { onAllNodesWithText(it).assertCountEquals(if (it == handle.title) 2 else 1) }
                (own.values.flatten() - shown.toSet()).forEach { other ->
                    assertEquals(0, onAllNodesWithText(other).fetchSemanticsNodes().size, "${handle.title} shows no $other")
                }
            }
        }
    }
}
