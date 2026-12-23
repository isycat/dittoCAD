package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Dissolve on faces (docs/ux-standards.md §10): each face picked goes from its solid and the faces round it close the
 * gap, whatever made the solid. It is an operation: what is left is the solid's deleted faces, listed with it, and
 * nothing of the Dissolve; where the gap cannot close, nothing changes and no step is left to undo.
 */
class DissolveFacesTest {
    private fun sessionOf(profile: ProfileDefinition) = Session(Part().adding("solid", ExtrudeFeature(profile, DEPTH)).first, "solid")

    private fun Session.solid() = evaluation.solids.getValue(BodyId("F1"))

    private fun Session.volume() = MassProperties.of(solid()).volume

    private fun Session.pick(vararg names: String) =
        view.select(Selection.Faces(names.map { name -> FaceKey("F1", solid().faces.single { it.name.value == name }) }))

    /** A wall of a six-sided prism: flat, and not its top or bottom. */
    private fun Session.wall() = solid().faces.first { face ->
        val plane = face.surface as? Plane
        plane != null && kotlin.math.abs(plane.frame.z.normalized().z) < 0.5
    }.name.value

    @Test
    fun aWallOfAPrismDissolvedIsClosedByTheWallsBesideIt() {
        val session = sessionOf(ProfileDefinition.Polygon("10 mm", "6"))
        val workspace = Workspace(session)
        val hexagon = 3 * sqrt(3.0) / 2 * 100.0
        assertEquals(hexagon * 20.0, session.volume(), 1e-6, "a regular hexagon, 20 deep")
        session.pick(session.wall())
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
        // The two walls beside it run on to where they meet: an equilateral triangle on the wall's width more.
        assertEquals((hexagon + sqrt(3.0) / 4 * 100.0) * 20.0, session.volume(), 1e-6)
        assertEquals(7, session.solid().faces.size, "five walls, the top and the bottom")
        val left = session.part.features.map { it.definition }
        assertTrue(left.first() is ExtrudeFeature, "the prism stays: $left")
        val deleted = assertNotNull(left.last() as? FaceDeleteFeature, "its deleted face is listed with it: $left")
        assertEquals(BodyId("F1"), deleted.body, "deleted from the solid it was picked on")
        assertEquals(2, left.size, "and nothing of the Dissolve is kept")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(hexagon * 20.0, session.volume(), 1e-6, "one undo, the wall back")
        assertEquals(1, session.part.features.size)
    }

    @Test
    fun aDissolveThatCannotCloseChangesNothingAndLeavesNoUndoStep() {
        val session = sessionOf(ProfileDefinition.Rectangle("40 mm", "40 mm"))
        val workspace = Workspace(session)
        val before = session.document
        session.pick("F1.top")
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        assertEquals(before, session.document, "the walls round a block's top never meet: nothing is changed")
        assertNotNull(session.view.refused, "and why is said")
        assertTrue(!workspace.runCommand(Commands.UNDO), "nothing to undo")
    }

    @Test
    fun aFilletsFaceDissolvedLeavesTheFilletAsDeleteDoes() {
        val session = sessionOf(ProfileDefinition.Rectangle("40 mm", "40 mm"))
        val workspace = Workspace(session)
        val edges = listOf("F1.side0", "F1.side2").map { side ->
            val edge = Blends.edgesBetween(session.solid(), FaceName("F1.top"), FaceName(side)).single()
            EdgeKey("F1", edge, setOf(FaceName("F1.top"), FaceName(side)))
        }
        session.view.select(Selection.Edges(edges))
        assertTrue(workspace.runCommand(Commands.FILLET))
        val round = session.solid().faces.single { it.name.value.startsWith("F2[") && "side0" in it.name.value }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", round))))
        assertTrue(workspace.runCommand(Commands.DISSOLVE))
        val fillet = session.part.features.last().definition as? BlendFeature
        assertEquals(1, fillet?.edges?.size, "the fillet rounds one edge less, and no deleted faces are added")
        assertEquals(emptyList(), session.evaluation.problems.map { it.said.toString() })
    }

    @Test
    fun dissolveTakesFacesAloneAndNothingElsePickedBeside() {
        val session = sessionOf(ProfileDefinition.Rectangle("40 mm", "40 mm"))
        val workspace = Workspace(session)
        assertTrue(!workspace.runCommand(Commands.DISSOLVE), "nothing picked, nothing to dissolve")
        session.view.select(Selection.Feature(session.part.features.single().id))
        assertTrue(!workspace.runCommand(Commands.DISSOLVE), "a whole element is deleted, not dissolved")
        assertEquals(null, CadKeys.DEFAULTS[Commands.DISSOLVE], "it starts with no key of its own")
    }

    private companion object {
        const val DEPTH = "20 mm"
    }
}
