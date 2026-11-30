package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Several faces moved at once: the faces picked, Move face, the
 * distance typed, each face moved along its own normal, one step to undo. Applied, each face is its own volume's face
 * moved, no element of its own (report 166).
 */
class SeveralFacesMoveTest {
    private val session =
        Session(Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")).first, "block")
    private val workspace = Workspace(session)

    private fun flat(normal: Vec3): FaceKey = session.view.shown.faces.first { key ->
        key.face.surface is Plane && key.face.normalAt(key.face.edges.first().midpoint).distanceTo(normal) < 1e-9
    }

    private fun bounds() = session.evaluation.bodies.getValue(BodyId("F1")).bounds

    @Test
    fun twoFacesPickedMoveTogetherEachAlongItsOwnNormal() {
        val (top, right) = flat(Vec3.Z) to flat(Vec3.X)
        session.view.select(Selection.Faces(listOf(top, right)))
        val before = session.historyLength
        assertTrue(workspace.runCommand(Commands.PRESS_PULL), "Move face takes several faces")
        val move = assertIs<FaceMoveFeature>(session.part.features.last().definition)
        assertEquals(listOf(top.face.name.value, right.face.name.value), move.faces.map { it.value })
        assertEquals(SizeField.DISTANCE, session.view.opening?.field, "its distance open to type")
        assertEquals(before + 1, session.historyLength, "one step to undo")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(15.0, bounds().max.z, 1e-9, "the top 5 mm up")
        assertEquals(45.0, bounds().max.x, 1e-9, "the right side 5 mm out")
        // Applied, each face is the block's own face moved: no element is kept for it (report 166).
        session.applyTool()
        assertEquals(emptyList(), session.part.features.filter { it.definition is FaceMoveFeature }, "no element kept")
        assertEquals(2, session.part.features.single().faceLocations.size, "the block holds both faces' places")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(15.0, bounds().max.z, 1e-9, "the top still 5 mm up")
        assertEquals(45.0, bounds().max.x, 1e-9, "the right side still 5 mm out")
        session.undo()
        assertEquals(10.0, bounds().max.z, 1e-9, "one step to undo")
        assertEquals(40.0, bounds().max.x, 1e-9)
    }

    /** One of its faces gone, the face move moves the rest; its last gone, it goes. */
    @Test
    fun aFaceMoveWithoutOneOfItsFacesMovesTheRest() {
        val move = FaceMoveFeature(
            dittocad.model.document.FaceReference("F1.top"),
            "5 mm",
            others = listOf(dittocad.model.document.FaceReference("F1.side1")),
        )
        val rest = assertIs<FaceMoveFeature>(move.without(FeatureReference.Face(move.face)))
        assertEquals(listOf("F1.side1"), rest.faces.map { it.value })
        assertEquals(null, rest.without(FeatureReference.Face(rest.face)))
    }
}
