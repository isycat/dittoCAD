package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.model.document.ElementId
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §11: every tool opens with nothing picked, from the palette, its button or its key, says what it
 * waits for and takes the clicks on the model as its picks, running as soon as they are enough (report 641); a shell is
 * offered on a volume or an element whole (645: "no shell tool option while selecting a composite element").
 */
class WaitingToolsTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view get() = sample.view

    private fun edge() = Pickables(view.shown).edges.map { it.key }.first { it.body == "F1" && it.edge.curve is Line && it.faces.size == 2 }

    @Test
    fun everyToolCanBeChosenWithNothingPickedAndNoneIsOfferedBesideNothing() {
        view.select(Selection.Empty)
        val listed = paletteCommands(workspace).map { it.id }
        val waiting = workspace.commands.filter { it.picks?.waits == true }.map { it.id }.toSet()
        assertEquals(WAITING, waiting, "each tool that works on picks declares them")
        waiting.forEach { id ->
            val command = workspace.commands.first { it.id == id }
            assertTrue(command.available(workspace), "$id can be chosen")
            assertTrue(id in listed, "$id is in the palette")
            assertFalse(command.inMenu(workspace), "$id is not offered beside nothing")
        }
    }

    @Test
    fun aFilletChosenWithNothingPickedWaitsThenOpensOnTheEdgeClicked() {
        view.select(Selection.Empty)
        val before = sample.part.features.size
        workspace.runCommand(Commands.FILLET)
        val open = assertIs<OpenTool.Awaiting>(sample.openTool())
        assertEquals("Pick edges, faces or volumes to round", open.says)
        assertEquals(before, sample.part.features.size, "nothing made yet")
        view.constructClicked(Pick.OnEdge(edge()))
        assertIs<OpenTool.Operation>(sample.openTool(), "the edge is enough: the fillet opens on it")
        assertEquals(before + 1, sample.part.features.size)
    }

    @Test
    fun aShellChosenWithNothingPickedOpensOnTheFaceClickedForEnterToApply() {
        view.select(Selection.Empty)
        val before = sample.part.features.size
        workspace.runCommand(Commands.SHELL)
        assertIs<OpenTool.Awaiting>(sample.openTool())
        val top = view.shown.faces.first { key ->
            key.body == "F1" &&
                (key.face.surface as? Plane)?.frame?.z?.z?.let { abs(it) > 0.5 } == true
        }
        view.constructClicked(Pick.OnFace(top))
        assertEquals(before + 1, sample.part.features.size)
        assertIs<OpenTool.Operation>(sample.openTool(), "the shell opens for Enter or Escape, not made by the click alone")
    }

    @Test
    fun aToolWaitingPutsDownWhatCannotServeItAndCancelPutsItBack() {
        view.select(Selection.Feature(sample.part.features.first().id))
        val picked = view.selection
        workspace.runCommand(Commands.MAKE_PARALLEL)
        assertIs<OpenTool.Awaiting>(sample.openTool())
        assertEquals(Selection.Empty, view.selection, "a volume is no face to hold")
        sample.cancelTool()
        assertNull(sample.openTool())
        assertEquals(picked, view.selection, "picked again as it was")
    }

    @Test
    fun withTheDocumentLookedAtWholeTheFaceClickedOpensItsPartAndTheToolRuns() {
        val own = sample.active
        sample.addPart()
        view.enterPart(null)
        val before = sample.document.part(own).features.size
        assertTrue(workspace.runCommand(Commands.FILLET))
        val face = view.shown.faces.first { view.drawing.partOf(it.body) == own && it.face.name.value == "F1.top" }
        view.constructClicked(Pick.OnFace(face))
        assertTrue(view.inPart)
        assertEquals(own, sample.active)
        assertIs<OpenTool.Operation>(sample.openTool(), "the face is enough: the fillet opens on it")
        assertEquals(before + 1, sample.part.features.size)
    }

    @Test
    fun escapeClosesTheToolWaitingAndNothingElse() = listOf(true, false).forEach { open ->
        view.enterPart(sample.active.takeIf { open })
        workspace.commands.filter { it.picks?.waits == true }.forEach { command ->
            assertTrue(workspace.runCommand(command.id), command.id)
            assertIs<OpenTool.Awaiting>(sample.openTool(), command.id)
            assertTrue(workspace.runCommand(Commands.BACK), "${command.id}: Escape does something")
            assertNull(sample.openTool(), command.id)
            assertEquals(open, view.inPart, "${command.id}: the part stays as it was")
        }
    }

    @Test
    fun aToolChosenOnWhatServesItRunsAtOnce() {
        view.select(Selection.Edges(listOf(edge())))
        val before = sample.part.features.size
        workspace.runCommand(Commands.CHAMFER)
        assertEquals(before + 1, sample.part.features.size)
        assertFalse(sample.openTool() is OpenTool.Awaiting)
    }

    @Test
    fun aShellIsOfferedOnAVolumeAndOnAnElementAndHollowsIt() {
        view.select(Selection.Feature(sample.part.features.first().id))
        val shell = workspace.commands.first { it.id == Commands.SHELL }
        assertTrue(shell.inMenu(workspace), "beside a volume")
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val parts = Workspace(bracket)
        bracket.view.select(Selection.Element(ElementId("E1")))
        assertTrue(parts.commands.first { it.id == Commands.SHELL }.inMenu(parts), "beside an element")
        parts.runCommand(Commands.SHELL)
        val made = bracket.part.features.last()
        assertIs<ShellFeature>(made.definition)
        assertIs<FeatureOutcome.Done>(bracket.evaluation.outcomes[made.id], "${bracket.evaluation.outcomes[made.id]}")
    }

    private companion object {
        val WAITING = setOf(
            Commands.FILLET, Commands.CHAMFER, Commands.SHELL, Commands.DRAFT, Commands.CUT, Commands.CUT_WITH_FACE,
            Commands.TURN_FACE, Commands.MAKE_PARALLEL, Commands.LINK_DISTANCE, Commands.MAKE_COINCIDENT,
            Commands.MAKE_CONCENTRIC, Commands.MAKE_TANGENT, Commands.JOIN, Commands.ADD_STOPS, Commands.PATTERN,
            Commands.MIRROR, SketchCommands.EXTRUDE, SketchCommands.CUT, SketchCommands.REVOLVE, SketchCommands.SWEEP,
            SketchCommands.LOFT,
            MoveCommands.MOVE, MoveCommands.ROTATE, MoveCommands.SCALE, MoveCommands.SET_ORIGIN, ImageCommands.SCALE_BY_DIMENSION,
        )
    }
}
