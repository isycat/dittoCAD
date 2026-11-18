package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A fillet added to one face or edge goes beside what it acts on, never to the end of the list, by the app's
 * own commands with nothing open for editing: an element holds a plate and a block, and a fillet, chamfer or shell
 * picked on the block goes into the element after the block, the element left closed; with a cut outside the element
 * through the block, it goes after the cut, at the part's level.
 */
class ScopedFeaturesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("30 mm", "0 mm", "0 mm"))

    private fun session(cut: Boolean): Pair<Session, Workspace> {
        val (holding, element) = Part().addingElement("element")
        val part = holding.adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"), element = element).first
            .adding("block", block, element = element).first
            .let { made ->
                if (!cut) return@let made
                val hole = ExtrudeFeature(
                    ProfileDefinition.Rectangle("4 mm", "4 mm"),
                    "30 mm",
                    origin = listOf("38 mm", "8 mm", "-10 mm"),
                    operation = Operation.Cut(),
                )
                made.adding("hole", hole).first
            }
        val session = Session(part, "element")
        return session to Workspace(session)
    }

    private fun Session.body() = evaluation.bodies.getValue(BodyId("F2"))

    private fun Session.pickTopEdge() {
        val faces = setOf(FaceName("F2.side0"), FaceName("F2.top"))
        val edge = Blends.edgesBetween(body(), FaceName("F2.side0"), FaceName("F2.top")).single()
        view.select(Selection.Edges(listOf(EdgeKey("F2", edge, faces))))
    }

    private fun Session.order() = evaluation.order.map { id -> part.features.single { it.id == id }.name }

    @Test
    fun aFeatureOnTheBlockGoesInWithItAndTheElementStaysClosed() {
        listOf(Commands.FILLET, Commands.CHAMFER, Commands.SHELL).forEach { command ->
            val (session, workspace) = session(cut = false)
            if (command == Commands.SHELL) {
                session.view.select(Selection.Faces(listOf(FaceKey("F2", session.body().faces.single { it.name == FaceName("F2.top") }))))
            } else {
                session.pickTopEdge()
            }
            assertTrue(workspace.runCommand(command), "$command")
            val made = session.part.features.last()
            assertEquals(session.part.elements.single().id, made.element, "$command: in the element")
            assertNull(session.view.editing, "$command: nothing opened")
            assertEquals(emptyList(), session.evaluation.problems, "$command")
            assertEquals(listOf("plate", "block", made.name), session.order(), "$command: after the block")
        }
    }

    /** Report 450, found in the exe: Extrude on a face picked alone, no sketch, landed at the part's level. */
    @Test
    fun anExtrusionOfTheBlocksFaceGoesInWithItAndTheElementStaysClosed() {
        val (session, workspace) = session(cut = false)
        session.view.select(Selection.Faces(listOf(FaceKey("F2", session.body().faces.single { it.name == FaceName("F2.top") }))))
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE))
        val made = session.part.features.last()
        assertEquals(session.part.elements.single().id, made.element, "in the element")
        assertNull(session.view.editing, "nothing opened")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(listOf("plate", "block", made.name), session.order(), "after the block")
    }

    @Test
    fun aFeatureOnTheBlockACutOutsideChangedGoesAfterTheCut() {
        val (session, workspace) = session(cut = true)
        session.pickTopEdge()
        assertTrue(workspace.runCommand(Commands.FILLET))
        assertNull(session.part.features.last().element, "at the part's level, where the hole is")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(listOf("plate", "block", "hole", "Fillet"), session.order())
    }
}
