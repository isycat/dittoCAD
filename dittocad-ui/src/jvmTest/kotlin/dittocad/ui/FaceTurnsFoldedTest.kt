package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.RotationAxis
import dittocad.model.document.alone
import dittocad.model.document.rotationsHeld
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 616: a face's rotation is an attribute of the element that made it, never an element of its own. However often
 * a face is rotated by its rings, its rotations are held by the feature that made it, each about the face's own axis it
 * was rotated about, and the face lies as the rotations one after another lay it.
 */
class FaceTurnsFoldedTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val face = FaceReference("F1.top")

    private fun top() = sample.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.top" }

    /** Turns the plate's top by its ring [axis], [degrees], in one drag. */
    private fun turn(axis: Int, degrees: Double): Transform {
        sample.view.select(Selection.Faces(listOf(top())))
        val ring = sample.faceRingsOf(top())[axis]
        sample.beginGesture()
        sample.dragTo(null, checkNotNull(ring.drag(degrees)))
        sample.endGesture()
        return Transform.rotation(ring.direction, Math.toRadians(degrees), ring.at)
    }

    private fun normal() = (top().face.surface as Plane).frame.z.normalized()

    @Test
    fun turnsOfOneFaceAreOneTurnFoldedIntoWhatMadeIt() {
        val features = sample.part.features.map { it.id }
        val up = Vec3(0.0, 0.0, 1.0)
        val once = turn(0, 8.0)
        val twice = turn(1, 6.0)
        val thrice = turn(0, -3.0)
        assertEquals(emptyList(), sample.evaluation.problems)
        assertEquals(features, sample.part.features.map { it.id }, "no Turn element")
        assertEquals(
            listOf(RotationAxis.OwnAxis(face, 0), RotationAxis.OwnAxis(face, 1), RotationAxis.OwnAxis(face, 0)),
            sample.part.feature(plate).faceRotations.map { it.about },
            "each about the face's own axis it was rotated about, in the plate",
        )
        val expected = thrice.direction(twice.direction(once.direction(up))).normalized()
        assertTrue((normal() - expected).length < 1e-6, "the face lies as the three turns lay it: ${normal()}, $expected")
    }

    @Test
    fun aFaceTurnedBackHoldsNoTurn() {
        turn(0, 8.0)
        turn(0, -8.0)
        assertTrue(sample.part.feature(plate).faceRotations.isEmpty())
        assertTrue((normal() - Vec3(0.0, 0.0, 1.0)).length < 1e-9)
    }

    /** On a volume moved and turned, the turn is written where it is made and carried with it, so the face still lies as turned. */
    @Test
    fun aMovedVolumesFaceTurnsWhereItStands() {
        val moved = sample.part.feature(plate).let {
            it.copy(location = listOf("15 mm", "-5 mm", "3 mm"), rotation = listOf("10 deg", "0 deg", "30 deg"))
        }
        sample.change(sample.part.updating(plate) { moved.copy(origin = it.origin) })
        val before = normal()
        val once = turn(0, 8.0)
        val twice = turn(1, 6.0)
        assertEquals(emptyList(), sample.evaluation.problems)
        val expected = twice.direction(once.direction(before)).normalized()
        assertTrue((normal() - expected).length < 1e-6, "${normal()}, $expected")
        assertEquals(2, sample.part.feature(plate).faceRotations.size)
    }

    /** Turns made as elements before are taken into the one folded turn as the face is turned again. */
    @Test
    fun turnsMadeAsElementsBeforeAreFoldedIntoOne() {
        val first = turn(0, 5.0)
        val folded = sample.part.feature(plate).faceRotations.single()
        sample.change(
            sample.part.updating(plate) { it.copy(faceRotations = emptyList()) }.adding("extension", folded.alone()).first,
        )
        val second = turn(1, 4.0)
        assertEquals(2, sample.part.features.last().rotationsHeld.size, "rotated again on the extension that rotates it last")
        val expected = second.direction(first.direction(Vec3(0.0, 0.0, 1.0))).normalized()
        assertTrue((normal() - expected).length < 1e-6, "${normal()}, $expected")
    }
}
