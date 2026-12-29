package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Nothing picked is a state every tool passes through (owner, 2026-11-20): the last pick of a fillet or chamfer can be
 * taken out by a click, and a small × in every tool that works on picked geometry lets go of them all, one shared path
 * ([clearToolPicks]); the tool stays open, with no failure, and applied with nothing picked it makes nothing.
 */
class ToolPicksTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = BodyId("F1")
    private val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
    private val edge by lazy {
        EdgeKey(
            plate.value,
            Blends.edgesBetween(sample.evaluation.solids.getValue(plate), FaceName("F1.top"), FaceName("F1.side0")).first(),
            faces,
        )
    }

    private fun fillet(): BlendFeature {
        sample.view.select(Selection.Edges(listOf(edge)))
        assertTrue(workspace.runCommand(Commands.FILLET))
        assertIs<OpenTool.Operation>(sample.openTool(), "the fillet is open as a tool")
        return blend()
    }

    private fun blend() = assertIs<BlendFeature>(sample.part.features.last().definition)

    @Test
    fun aClickTakesOutAFilletsLastEdgeAndTheToolStaysOpenWithNoFailure() {
        val features = fillet().let { sample.part.features.size }
        assertEquals(1, sample.toolPicks()?.size)
        sample.pickThrough(Pick.OnEdge(edge), adding = true)
        assertTrue(blend().isEmpty, "its last edge taken out")
        assertEquals(0, sample.toolPicks()?.size)
        assertIs<OpenTool.Operation>(sample.openTool(), "still open")
        assertEquals(emptyList(), sample.evaluation.problems, "nothing picked is no failure")
        sample.pickThrough(Pick.OnEdge(edge), adding = true)
        assertEquals(1, sample.toolPicks()?.size, "picked again")
        sample.pickThrough(Pick.OnEdge(edge), adding = true)
        sample.applyTool()
        assertNull(sample.openTool(), "Enter closes it")
        assertEquals(features - 1, sample.part.features.size, "applied with nothing picked, nothing is made")
    }

    @Test
    fun theCrossLetsGoOfEveryPickOfAFilletAndOfAConstructionToolWithoutClosingThem() {
        fillet()
        sample.clearToolPicks()
        assertTrue(blend().isEmpty)
        assertIs<OpenTool.Operation>(sample.openTool(), "the fillet stays open")
        assertEquals(emptyList(), sample.evaluation.problems)
        sample.cancelTool()

        sample.view.select(Selection.Edges(listOf(edge)))
        workspace.runCommand(checkNotNull(HoldTools.PLANE.opener).id)
        assertEquals(1, sample.toolPicks()?.size)
        sample.clearToolPicks()
        assertEquals(Selection.Empty, sample.view.selection)
        assertEquals(0, sample.toolPicks()?.size)
        assertIs<OpenTool.Construct>(sample.openTool(), "the plane tool stays open")
        assertNull((sample.openTool() as OpenTool.Construct).tool.made, "showing nothing")
    }

    @Test
    fun aClickInTheConstructionToolIsItsPickAndTheInspectorStaysTheTools() {
        // With the point tool open, a click on a face is the tool's pick: the inspector shows the tool, never the face
        // as if the tool were left (owner, 2026-11-20).
        sample.view.select(Selection.Empty)
        workspace.runCommand(checkNotNull(HoldTools.POINT.opener).id)
        assertTrue(sample.inspectsPicks.not(), "the panel is the tool's")
        sample.view.constructClicked(Pick.OnEdge(edge))
        assertIs<OpenTool.Construct>(sample.openTool(), "still the tool")
        assertTrue(sample.inspectsPicks.not(), "still the tool's panel, not the edge's")
        assertEquals(1, sample.toolPicks()?.size)
    }

    @Test
    fun everyToolThatWorksOnPicksHasTheCross() {
        val panel = ToolPanelTest()
        listOf(OpenTool.Construct::class, OpenTool.Awaiting::class, OpenTool.Operation::class).forEach { kind ->
            panel.kinds.first { kind.isInstance(it) }.let(panel::open)
            assertTrue(panel.sample.toolPicks() != null, "${kind.simpleName} counts its picks, for the ×")
            panel.sample.cancelTool()
        }
    }
}
