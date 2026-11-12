package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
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
    fun aPickedFaceIsPressedOrPulledWithItsDistanceOpen() {
        session.view.select(Selection.Faces(listOf(flat(Vec3.Z))))
        assertTrue(workspace.runCommand(Commands.PRESS_PULL))
        val made = session.part.features.last()
        assertIs<FaceMoveFeature>(made.definition)
        assertEquals(Opening(made.id, SizeField.DISTANCE), session.view.opening, "its distance open to type")
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun twoFacesMeetingAlongAnEdgeTurnTheSecondAboutIt() {
        session.view.select(Selection.Faces(listOf(flat(Vec3.Z), flat(Vec3.Z * -1.0))))
        assertFalse(workspace.available(Commands.TURN_FACE), "the top and the bottom share no edge")
        val (front, top) = flat(Vec3.Y * -1.0) to flat(Vec3.Z)
        session.view.select(Selection.Faces(listOf(front, top)))
        assertTrue(workspace.runCommand(Commands.TURN_FACE))
        val turn = assertIs<FaceTurnFeature>(session.part.features.last().definition)
        assertEquals(top.face.name.value to front.face.name.value, turn.face.value to turn.about.value, "the top, about the front")
        assertEquals(emptyList(), session.evaluation.problems)
        val leaning = session.view.shown.faces.single { it.face.name == top.face.name }.face.let { it.normalAt(it.edges.first().midpoint) }
        assertEquals(10.0, acos(leaning dot Vec3.Z) * 180.0 / PI, 1e-6, "leaning as far as it was made to")
    }
}
