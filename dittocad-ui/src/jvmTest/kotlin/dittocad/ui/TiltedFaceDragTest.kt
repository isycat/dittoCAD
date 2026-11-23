package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.evaluation.middleOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face its holder turns as well as moves, dragged in the view, moves as far as it is dragged: its location carries its
 * plane before its turn, and the turned face's corners slide along the edges round it, so the drag writes the location
 * that brings its middle there, held by what made it or by its extension alike, turned about a line that stays or about
 * its own edge.
 */
class TiltedFaceDragTest {
    private val post = FeatureId("F1")
    private val top = FaceReference("F1.top")

    // Turned 10 degrees about a line along Y through the middle of the post's foot.
    private val turn = FaceRotation(top, RotationAxis.Fixed(listOf(-25.0, 5.0, 0.0), listOf(0.0, 1.0, 0.0)), "10 deg")

    private val made = Part().adding(
        "post",
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")),
    ).first

    private fun dragged(part: Part) {
        val session = Session(part, "tilted")
        val mover = Mover.Face(top)
        fun middle() = middleOf(session.evaluation.bodies.getValue(BodyId(post.value)).faces.single { it.name.value == top.value })
        val before = middle()
        val found = session.faceLocationIn(session.document, mover)
        val next: Document = session.faceMoved(session.document, mover, Vec3(0.0, 0.0, 4.0))
        session.change(assertNotNull(next.partsById[session.active]))
        assertEquals(4.0, middle().z - before.z, 1e-6, "its middle 4 mm up, as dragged")
        val moved = session.faceLocationIn(session.document, mover) - found
        assertTrue((moved - (middle() - before)).length <= 1e-6, "where the view finds it moved: $moved")
    }

    @Test
    fun aFaceTurnedByWhatMadeItMovesAsFarAsItIsDragged() = dragged(made.updating(post) { it.copy(faceRotations = listOf(turn)) })

    @Test
    fun aFaceTurnedByItsExtensionMovesAsFarAsItIsDragged() =
        dragged(made.adding("extension", FaceMoveFeature(top, "0 mm", rotations = listOf(turn))).first)

    @Test
    fun aFaceTurnedAboutItsOwnEdgeMovesAsFarAsItIsDragged() {
        // Turned about the edge it meets its first side at, which slides up that side as the face is located.
        val own = FaceRotation(top, RotationAxis.Edge(EdgeReference(top, FaceReference("F1.side0"))), "10 deg")
        dragged(made.updating(post) { it.copy(faceRotations = listOf(own)) })
    }
}
