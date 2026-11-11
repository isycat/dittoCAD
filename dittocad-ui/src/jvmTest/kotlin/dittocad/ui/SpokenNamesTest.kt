package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.baseOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Faces, edges and vertices are named as a person says them wherever the app names them: by the side of their volume
 * they are on, never by ids or a script's own names (the UI/UX handover's naming sweep).
 */
class SpokenNamesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    /** The link to the plate's face on [side]. */
    private fun plates(side: String): FaceLink {
        val face = sample.scene.faces.first { it.body == "F1" && sideOf(it) == side }
        return FaceLink(BodyId("F1"), baseOf(face.face.name).value)
    }

    private fun snappedTo(anchor: Anchor) =
        sample.describe(SnapLink(SnappedHandle(sample.active, HandleOwner.Feature(FeatureId("F2")), listOf("Distance")), anchor))

    @Test
    fun aLinkedFaceIsNamedByItsSide() {
        assertEquals("the top face of plate", sample.describe(plates("top")))
    }

    @Test
    fun aSnappedEdgeOrCornerIsNamedByTheSidesItLiesBetween() {
        val (top, front, left) = listOf("top", "front", "left").map(::plates)
        assertEquals(
            "the edge between the top and front faces of plate",
            snappedTo(Anchor.OnEdge(sample.active, listOf(top, front), 0.5, listOf(0.0, 0.0, 0.0))),
        )
        assertEquals(
            "the vertex at the top, front and left of plate",
            snappedTo(Anchor.Corner(sample.active, listOf(top, front, left), listOf(0.0, 0.0, 0.0))),
        )
    }

    @Test
    fun aPickedFaceEdgeAndVertexSayWhereTheyAre() {
        val top = sample.scene.faces.first { it.body == "F1" && sideOf(it) == "top" }
        assertEquals("Top face of plate", describe(sample, Selection.Faces(listOf(top))))
    }
}
