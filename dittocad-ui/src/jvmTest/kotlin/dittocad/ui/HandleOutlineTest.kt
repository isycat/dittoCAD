package dittocad.ui

import androidx.compose.ui.unit.Density
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face's arrow is drawn with a black outline a pixel wide, so it reads on any face; the move handle's arrows, squares
 * and rings have none.
 */
class HandleOutlineTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val seen = Seen(sample.view.camera.turnedTo(StandardView.ISOMETRIC.direction), WIDTH, HEIGHT)

    private fun drawn(): List<DrawnHandle> = with(Density(1f)) { drawnHandles(handlesShown(sample)?.second.orEmpty(), seen) }

    @Test
    fun aFacesArrowIsOutlined() {
        sample.view.select(sample.view.shown.faces.first { it.body == "F1" && it.face.name.value == "F1.top" })
        val arrows = drawn().filter { it.grab is Grab.Along }
        assertTrue(arrows.isNotEmpty(), "the plate's top has an arrow")
        assertTrue(arrows.all(::outlined), "each face's arrow outlined: ${arrows.map { it.key }}")
    }

    @Test
    fun theMoveHandleIsNot() {
        sample.view.select(Selection.Feature(FeatureId("F1")))
        val parts = drawn().filter(::inGizmo)
        assertTrue(parts.isNotEmpty(), "the plate picked shows the move handle")
        assertTrue(parts.none(::outlined), "no part of the move handle outlined: ${parts.filter(::outlined).map { it.key }}")
    }

    private companion object {
        const val WIDTH = 1200
        const val HEIGHT = 800
    }
}
