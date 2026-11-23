package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.middleOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A face's location and rotation, held by a volume that is itself turned, are written where the volume makes the face:
 * moving or turning the face in the view moves or turns it there by just that, as the engine carries it.
 */
class TurnedFaceHoldersTest {
    private val post = FeatureId("F1")

    // A post 10 mm square, standing upside down, turned half about X: its top 30 mm up, facing down, its foot at 40 mm.
    private val part = Part().adding(
        "post",
        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")),
    ).first.let { made ->
        made.updating(post) {
            it.copy(
                location = listOf("-30 mm", "0 mm", "40 mm"),
                origin = listOf("-30 mm", "0 mm", "0 mm"),
                rotation = listOf("180 deg", "0 deg", "0 deg"),
            )
        }
    }
    private val session = Session(part, "turned")
    private val top = Mover.Face(FaceReference("F1.top"))

    private fun shown(document: Document) = session.change(assertNotNull(document.partsById[session.active]))

    private fun topFace(): Face = session.evaluation.bodies.getValue(BodyId(post.value)).faces.single { it.name.value == "F1.top" }

    @Test
    fun aFaceMovedOnATurnedVolumeMovesAsFarAsItIsDragged() {
        shown(session.faceMoved(session.document, top, Vec3(0.0, 0.0, -4.0)))
        assertEquals(26.0, session.evaluation.bodies.getValue(BodyId(post.value)).bounds.min.z, 1e-9, "its top 4 mm down")
        val found = session.faceLocationIn(session.document, top)
        assertTrue((found - Vec3(0.0, 0.0, -4.0)).length <= 1e-9, "where the view finds it moved: $found")
    }

    @Test
    fun aFaceTurnedOnATurnedVolumeTurnsAboutTheLinePicked() {
        val middle = middleOf(topFace())
        val angle = Math.toRadians(10.0)
        shown(session.faceTurned(session.document, top, Line(middle, Vec3.Y), angle))
        val turned = topFace()
        val expected = Transform.rotation(Vec3.Y, angle).direction(Vec3(0.0, 0.0, -1.0))
        val normal = turned.normalAt(middleOf(turned)).normalized()
        assertTrue((normal - expected).length <= 1e-9, "faces $normal, turned as $expected")
        assertTrue((middleOf(turned) - middle).length <= 1e-6, "about a line through its middle, which stays: ${middleOf(turned)}")
    }
}
