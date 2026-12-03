package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 374, a chamfer added after a shell goes after it, by the app's own commands: a block shelled,
 * an upright edge filleted, the fillet's row dragged above the shell's (report 367's steps, which leave every row with
 * its place as its priority), then a bottom edge chamfered. The chamfer applies after the shell.
 */
class MadeAfterShellTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun body() = session.evaluation.solids.getValue(BodyId("F1"))

    private fun pickEdge(first: String, second: String) {
        val faces = setOf(FaceName(first), FaceName(second))
        val edge = Blends.edgesBetween(body(), FaceName(first), FaceName(second)).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
    }

    private fun order() = session.evaluation.order.map { id -> session.part.features.single { it.id == id }.name }

    @Test
    fun aChamferMadeAfterRowsWereDraggedAppliesAfterTheShellThroughUndoAndRedo() {
        session.view.select(Selection.Faces(listOf(FaceKey("F1", body().faces.single { it.name == FaceName("F1.top") }))))
        assertTrue(workspace.runCommand(Commands.SHELL))
        pickEdge("F1.side0", "F1.side1")
        assertTrue(workspace.runCommand(Commands.FILLET))
        val (shell, fillet) = session.part.features.takeLast(2).map { Selection.Feature(it.id) }
        session.change(checkNotNull(session.placing(fillet, Drop.Beside(shell, after = false))))
        assertEquals(listOf("block", "Fillet", "Shell"), order(), "the fillet's row above the shell's")
        assertEquals(listOf(0, 0, -1), session.part.features.map { it.priority }, "the fillet alone given a place of its own")

        pickEdge("F1.bottom", "F1.side2")
        assertTrue(workspace.runCommand(Commands.CHAMFER))
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(listOf("block", "Fillet", "Shell", "Chamfer"), order(), "made last, it applies last")
        // Applied after the shell it leaves the hollow alone; before it, the hollow's edge would be cut too.
        val hollowWedge = (2 * sqrt(2.0) - 2).let { it * it } / 2
        val volume = MassProperties.of(body()).volume
        session.undo()
        assertEquals(listOf("block", "Fillet", "Shell"), order())
        val wedge = MassProperties.of(body()).volume - volume
        val edge = 2.0 * wedge / (2.0 * 2.0)
        assertTrue(abs(edge - 40.0) < 1e-6 || abs(edge - 30.0) < 1e-6, "a plain 2 mm wedge along the edge and no more: $wedge")
        assertTrue(hollowWedge * 26.0 > 1.0, "the other order would differ by more than a rounding")
        session.redo()
        assertEquals(listOf("block", "Fillet", "Shell", "Chamfer"), order(), "redone where it was")

        // Its row dragged above the shell's is the user's say: it then applies before the shell.
        val chamfer = Selection.Feature(session.part.features.last().id)
        session.change(checkNotNull(session.placing(chamfer, Drop.Beside(shell, after = false))))
        assertEquals(listOf("block", "Fillet", "Chamfer", "Shell"), order())
        assertEquals(emptyList(), session.evaluation.problems)
    }

    /**
     * The same report from inside an element: the block is an element's, a shell at the part's level, and the
     * element then opened for editing. A chamfer, fillet or draft made there cannot follow the shell from inside the
     * element, which is made before what is outside it applies (it was a problem, "depends on itself through Shell"):
     * each is made at the part's level, where the shell is, after it, and that level is opened.
     */
    @Test
    fun whatIsMadeInsideAnElementOnABodyShelledOutsideItIsMadeAtTheShellsLevel() {
        val made = listOf(Commands.CHAMFER, Commands.FILLET, Commands.DRAFT).associateWith { command ->
            val (holding, element) = Part().addingElement("boss")
            val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
            val inside = Session(holding.adding("block", block, element = element).first, "block")
            val commands = Workspace(inside)
            val body = { inside.evaluation.solids.getValue(BodyId("F1")) }
            val faces = { names: List<String> ->
                Selection.Faces(names.map { name -> FaceKey("F1", body().faces.single { it.name == FaceName(name) }) })
            }
            // Made on the element's block the shell would go in with it; one at the part's level is put there.
            inside.change(inside.part.adding("Shell", ShellFeature("2 mm", open = listOf(FaceReference("F1.top")))).first)
            val shelled = MassProperties.of(body()).volume
            inside.view.enter(element)
            if (command == Commands.DRAFT) {
                inside.view.select(faces((0..3).map { "F1.side$it" }))
            } else {
                val edge = Blends.edgesBetween(body(), FaceName("F1.bottom"), FaceName("F1.side2")).single()
                inside.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, setOf(FaceName("F1.bottom"), FaceName("F1.side2"))))))
            }
            assertTrue(commands.runCommand(command), command)
            val feature = inside.part.features.last()
            assertEquals(null, feature.element, "$command: made at the part's level, where the shell is")
            assertEquals(null, inside.view.editing, "$command: that level opened")
            assertEquals(Selection.Feature(feature.id), inside.view.selection, "$command: selected")
            assertEquals(feature.id, inside.evaluation.order.last(), "$command: applied last")
            assertTrue(inside.evaluation.problems.none { "depends on itself" in "${it.said}" }, "$command: ${inside.evaluation.problems}")
            inside.evaluation.problems to shelled - MassProperties.of(body()).volume
        }
        // A 2 mm chamfer's wedge and a 2 mm fillet's along the 40 mm edge of the shelled block, its hollow left alone.
        assertEquals(emptyList(), made.getValue(Commands.CHAMFER).first)
        assertTrue(abs(made.getValue(Commands.CHAMFER).second - 40.0 * 2.0) < 1e-6, "${made.getValue(Commands.CHAMFER).second}")
        assertEquals(emptyList(), made.getValue(Commands.FILLET).first)
        assertTrue(abs(made.getValue(Commands.FILLET).second - 40.0 * (4.0 - PI)) < 1e-6, "${made.getValue(Commands.FILLET).second}")
        assertEquals(emptyList(), made.getValue(Commands.DRAFT).first)
    }
}
