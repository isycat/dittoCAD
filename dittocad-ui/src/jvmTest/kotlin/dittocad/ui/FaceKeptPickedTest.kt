package dittocad.ui

import dittocad.model.document.FeatureId
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

/**
 * A face picked stays picked through an edit and after it, whatever its name becomes (regression case 60): split by a
 * cut, it is the piece nearest where it was.
 */
class FaceKeptPickedTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aFaceACutComesToSplitStaysPickedAsTheNearestPiece() {
        val front = sample.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.side0" }
        sample.view.select(front)
        // The hole moved to the plate's middle and made wide enough to cut right through its front face, splitting it.
        sample.dragTo(FeatureId("F3"), listOf(Change(Target.Origin(0), "35 mm"), Change(Target.Parameter("hole"), "25 mm")))
        val picked = assertIs<Selection.Faces>(sample.view.selection, "still picked").faces.single()
        assertEquals(baseOf(front.face.name), baseOf(picked.face.name), "a piece of the same face")
        assertNotEquals(front.face.name, picked.face.name, "split, so renamed")
        assertEquals(FeatureId("F1"), makerOf(picked.face.name))
    }
}
