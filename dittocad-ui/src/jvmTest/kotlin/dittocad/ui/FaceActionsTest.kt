package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.holding
import dittocad.model.document.rotationsHeld
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What a picked face offers among the selection's actions: one face a press or pull, two flat faces that meet along an
 * edge a turn of the second about it, each made with its value open to type.
 */
class FaceActionsTest {
    private val session =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")).first, "block")
    private val workspace = Workspace(session)

    private fun flat(normal: Vec3): FaceKey = session.view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    @Test
    fun facesPickedTogetherArePressedOrPulledWithTheirDistanceOpen() {
        // One face picked opens the move tool on it (FaceMoveToolTest); several move along their normals together.
        session.view.select(Selection.Faces(listOf(flat(Vec3.Z), flat(Vec3.X))))
        assertTrue(workspace.runCommand(Commands.PRESS_PULL))
        val made = session.part.features.last()
        assertEquals(1, assertIs<FaceMoveFeature>(made.definition).others.size, "both faces")
        assertEquals(Opening(made.id, SizeField.DISTANCE), session.view.opening, "its distance open to type")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun twoFacesMeetingAlongAnEdgeTurnTheSecondAboutIt() {
        session.view.select(Selection.Faces(listOf(flat(Vec3.Z), flat(Vec3.Z * -1.0))))
        assertFalse(workspace.runsOnPicks(Commands.TURN_FACE), "the top and the bottom share no edge")
        val (front, top) = flat(Vec3.Y * -1.0) to flat(Vec3.Z)
        session.view.select(Selection.Faces(listOf(front, top)))
        assertTrue(workspace.runCommand(Commands.TURN_FACE))
        val turn = session.part.features.flatMap { it.rotationsHeld }.single()
        assertEquals(top.face.name.value, turn.face.value, "the top")
        assertEquals(
            RotationAxis.Edge(EdgeReference(turn.face, FaceReference(front.face.name.value))),
            turn.about,
            "about its edge with the front",
        )
        assertEquals(emptyList(), session.evaluation.problems)
        val leaning = session.view.shown.faces.single { it.face.name == top.face.name }.face.let { it.normalAt(it.edges.first().midpoint) }
        assertEquals(10.0, acos(leaning dot Vec3.Z) * 180.0 / PI, 1e-6, "leaning as far as it was made to")
    }

    @Test
    fun aFaceAndAStraightEdgeTurnTheFaceAboutTheEdge() {
        val (top, front, bottom) = Triple(flat(Vec3.Z), flat(Vec3.Y * -1.0), flat(Vec3.Z * -1.0))
        val low = Pickables(session.view.shown).edges.map { it.key }
            .first { it.faces == setOf(front.face.name, bottom.face.name) }
        session.view.select(Selection.Mixed(listOf(top), listOf(low), emptyList()))
        assertTrue(workspace.runCommand(Commands.TURN_FACE))
        // The rotation is an attribute of what made the face, never an element of its own.
        val holder = session.part.features.single { it.rotationsHeld.isNotEmpty() }
        val turn = holder.rotationsHeld.single()
        assertIs<RotationAxis.Edge>(turn.about)
        assertEquals(emptyList(), session.evaluation.problems, "the top turned about a line below it")
        session.update(holder.id) {
            it.holding(listOf(turn.copy(about = RotationAxis.Principal(Axis.X, listOf("0 mm", "10 mm", "10 mm")))))
        }
        assertEquals(emptyList(), session.evaluation.problems, "and about a line along X through a point")
    }
}
