package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Round faces held from the selection's actions: one on another's axis, touching a face, or held at a size typed on the model. */
class RoundHoldsTest {
    // A 60 x 40 x 10 plate, a hole of radius 5 through it at (20, 20) and one of radius 3 at (40, 25).
    private val plate = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm")).first
        .adding("hole", hole("5 mm", "20 mm", "20 mm")).first
        .adding("pin", hole("3 mm", "40 mm", "25 mm")).first

    private fun hole(radius: String, x: String, y: String) =
        ExtrudeFeature(ProfileDefinition.Circle(radius), "-20 mm", origin = listOf(x, y, "15 mm"), operation = Operation.Cut())

    private fun Session.wall(radius: Double): FaceKey =
        view.shown.faces.single { (it.face.surface as? Cylinder)?.radius?.let { r -> kotlin.math.abs(r - radius) < 1e-9 } == true }

    private fun Session.volume() = MassProperties.of(evaluation.bodies.values.single()).volume

    @Test
    fun aHoleMadeConcentricWithAWiderHoleItWouldLieInsideSaysWhyAndStaysPut() {
        // Report 385: the narrow hole on the wide one's axis would hang wholly inside it.
        val session = Session(plate, "plate")
        session.view.select(Selection.Faces(listOf(session.wall(5.0), session.wall(3.0))))
        assertTrue(Workspace(session).runCommand(Commands.MAKE_CONCENTRIC))
        assertTrue("wholly inside" in assertNotNull(session.view.refused, "refused, saying why").message, "${session.view.refused}")
        assertTrue(session.part.features.none { it.definition is FaceConstraintFeature }, "not kept")
        assertEquals(40.0, (session.wall(3.0).face.surface as Cylinder).frame.origin.x, 1e-9, "left where it was")
    }

    @Test
    fun aHolesDiameterHeldStartsAtItsOwnAndIsTypedWhereItIsDrawn() {
        val session = Session(plate, "plate")
        session.view.select(Selection.Faces(listOf(session.wall(5.0))))
        assertTrue(Workspace(session).runCommand(Commands.HOLD_DIAMETER))
        val held = session.part.features.last()
        assertEquals("10 mm", assertIs<FaceConstraintFeature>(held.definition).distance, "held at the size it is")
        assertEquals(Opening(held.id, SizeField.DIAMETER), session.view.opening, "open to type")
        val drawn = assertNotNull(heldSize(held.definition as FaceConstraintFeature, session.view.shown), "drawn across the hole")
        assertIs<Annotation.Span>(drawn.annotation)
        session.update(held.id) { it.copy(definition = (it.definition as FaceConstraintFeature).copy(distance = "14 mm")) }
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(60.0 * 40.0 * 10.0 - PI * (49.0 + 9.0) * 10.0, session.volume(), 1e-6)
    }

    @Test
    fun aFlatFaceAndAHoleCanBeMadeTangentButNotConcentric() {
        val session = Session(plate, "plate")
        val top = session.view.shown.faces.first { it.face.surface is Plane }
        session.view.select(Selection.Faces(listOf(top, session.wall(5.0))))
        val workspace = Workspace(session)
        assertFalse(workspace.runsOnPicks(Commands.MAKE_CONCENTRIC), "a flat face has no axis")
        assertTrue(workspace.runsOnPicks(Commands.MAKE_TANGENT))
        assertFalse(workspace.runsOnPicks(Commands.HOLD_DIAMETER), "two faces picked")
        assertEquals(FaceConstraintKind.entries.count { it.single }, 2)
    }
}
