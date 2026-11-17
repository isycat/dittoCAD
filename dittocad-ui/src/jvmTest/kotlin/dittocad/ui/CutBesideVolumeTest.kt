package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** A flat face clicked with Ctrl beside a picked volume is what Cut cuts it with; a round face beside it is no cut's. */
class CutBesideVolumeTest {
    private val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("3 mm"),
                "30 mm",
                origin = listOf("20 mm", "10 mm", "-5 mm"),
                operation = Operation.Cut(),
            ),
        )
        .first
    private val session = Session(part, "cut")

    @Test
    fun aFlatFaceBesideAVolumeIsItsCutter() {
        val face = session.view.shown.faces.first { it.face.surface is Plane }
        val (targets, cutter) = checkNotNull(
            session.cutSetUp(Selection.Rows(listOf(Selection.Body(BodyId("F1")), Selection.Faces(listOf(face))))),
        )
        assertEquals(listOf(BodyId("F1")), targets)
        assertIs<Cutter.OnFace>(cutter)
    }

    @Test
    fun aRoundFaceBesideAVolumeCutsNothing() {
        val wall = session.view.shown.faces.first { it.face.surface is Cylinder }
        assertNull(session.cutSetUp(Selection.Rows(listOf(Selection.Body(BodyId("F1")), Selection.Faces(listOf(wall))))))
    }
}
